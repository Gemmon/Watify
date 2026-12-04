"""Reports, blocks and moderator actions on the database (#26, D-029, D-043).

- `watify.moderation.reports`: reporting a track, comment, playlist or profile; blocking.
- `watify.moderation.actions`: the moderation queue and the admin actions, each logged.

The rules live in `watify.domain.moderation`; who may see what lives in `watify.visibility`.
Each function runs in the caller's session, and the caller commits.
"""
