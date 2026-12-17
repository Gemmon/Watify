"""Moderation rules, the visibility conditions as SQL text, and request validation (#26)."""

from uuid import uuid4

import pytest
from pydantic import ValidationError

from watify.admin import main
from watify.api.routers.admin import ActionRequest
from watify.api.routers.moderation import NewReport
from watify.domain.moderation import (
    ACTION_TARGETS,
    STRIKES_FOR_UPLOAD_BAN,
    ModAction,
    ReportReason,
    TargetType,
    action_fits,
    uploads_banned_after,
)
from watify.visibility import (
    VIEWER_PARAM,
    comment_visible,
    not_blocked_with,
    playlist_visible,
    profile_visible,
    track_visible,
    visibility_params,
)


def test_every_action_has_targets_and_the_documented_ones_fit() -> None:
    assert set(ACTION_TARGETS) == set(ModAction)
    content = [TargetType.TRACK, TargetType.COMMENT, TargetType.PLAYLIST]
    assert all(action_fits(ModAction.REMOVE, t) for t in content)
    assert not action_fits(ModAction.REMOVE, TargetType.USER)
    assert all(action_fits(ModAction.RESTORE, t) for t in TargetType)
    assert all(action_fits(ModAction.WARN, t) for t in TargetType)
    assert action_fits(ModAction.CLEAR_PROFILE, TargetType.USER)
    assert not action_fits(ModAction.CLEAR_PROFILE, TargetType.TRACK)
    assert action_fits(ModAction.BAN, TargetType.USER)
    assert not action_fits(ModAction.BAN, TargetType.COMMENT)
    assert action_fits(ModAction.UPHOLD_COPYRIGHT_STRIKE, TargetType.TRACK)
    assert not action_fits(ModAction.UPHOLD_COPYRIGHT_STRIKE, TargetType.COMMENT)


def test_the_third_upheld_strike_bans_uploads() -> None:
    assert STRIKES_FOR_UPLOAD_BAN == 3
    assert [uploads_banned_after(n) for n in range(5)] == [False, False, False, True, True]


def test_enum_values_match_the_database_checks() -> None:
    assert {t.value for t in TargetType} == {"track", "comment", "user", "playlist"}
    assert {r.value for r in ReportReason} == {"copyright", "abuse", "spam", "other"}
    assert {a.value for a in ModAction} == {
        "remove",
        "restore",
        "clear_profile",
        "warn",
        "ban",
        "suspend",
        "uphold_copyright_strike",
    }


@pytest.mark.parametrize(
    "helper", [track_visible, comment_visible, playlist_visible, profile_visible]
)
def test_visibility_conditions_use_the_alias_and_the_viewer_parameter(helper: object) -> None:
    sql = helper("x")  # type: ignore[operator]
    assert f":{VIEWER_PARAM}" in sql
    assert "x." in sql
    # Both directions of a block.
    assert "vis_b.blocker_id" in sql and "vis_b.blocked_id" in sql
    for bad in ("x; DROP TABLE users", "a b", "1x", "X", "vis_t", ""):
        with pytest.raises(ValueError, match="alias"):
            helper(bad)  # type: ignore[operator]


def test_conditions_cover_blocks_removals_and_state() -> None:
    assert "status = 'published'" in track_visible("t")
    assert "visibility = 'public'" in track_visible("t")
    assert "removed_at IS NULL" in comment_visible("c")
    assert "c.deleted_at IS NULL" in comment_visible("c")
    assert "vis_p.deleted_at IS NOT NULL" in comment_visible("c")
    assert "removed_at IS NULL" in playlist_visible("p")
    # A comment is only as visible as its track.
    assert "FROM tracks vis_t" in comment_visible("c")


def test_not_blocked_with_takes_a_column_reference_only() -> None:
    assert "vis_b.blocked_id = t.owner_id" in not_blocked_with("t.owner_id")
    with pytest.raises(ValueError, match="column"):
        not_blocked_with("t.owner_id; DROP TABLE users")
    with pytest.raises(ValueError, match="column"):
        not_blocked_with("owner_id")


def test_visibility_params_carry_the_viewer() -> None:
    viewer = uuid4()
    assert visibility_params(viewer) == {VIEWER_PARAM: viewer}
    assert visibility_params(None) == {VIEWER_PARAM: None}


def test_report_and_action_requests_are_validated() -> None:
    target = str(uuid4())
    report = NewReport.model_validate(
        {"target_type": "track", "target_id": target, "reason": "copyright", "details": "  x "}
    )
    assert report.details == "x"
    plain = {"target_type": "user", "target_id": target, "reason": "spam"}
    assert NewReport.model_validate(plain).details is None
    for bad in (
        {**plain, "target_type": "album"},
        {**plain, "reason": "boring"},
        {**plain, "target_id": "nope"},
        {**plain, "details": "x" * 2001},
    ):
        with pytest.raises(ValidationError):
            NewReport.model_validate(bad)
    request = ActionRequest.model_validate(
        {"target_type": "track", "action": "remove", "note": " why "}
    )
    assert request.note == "why" and request.report_id is None
    with pytest.raises(ValidationError):
        ActionRequest.model_validate({"target_type": "track", "action": "explode"})
    with pytest.raises(ValidationError):
        ActionRequest.model_validate({"target_type": "track", "action": "warn", "note": "x" * 1001})


def test_the_admin_command_needs_a_subcommand_and_an_email() -> None:
    with pytest.raises(SystemExit) as no_command:
        main([])
    assert no_command.value.code == 2
    with pytest.raises(SystemExit) as no_email:
        main(["promote"])
    assert no_email.value.code == 2
