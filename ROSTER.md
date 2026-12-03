# Roster

The members that get jobs in this project (crew, version 1). One row per member, the main agent included. Fill a member's row before its first brief, and correct it after each run.

| Member | Where it runs | Skill it carries | Access it needs | Way home and receipt |
|---|---|---|---|---|
| main | this machine, this session: Claude Code · claude-opus-5-5 · xhigh | crew, version 1; rig (split-plan, version as copied into `.agents/skills/split-plan/`); rook-loop done-check, version as installed in `~/.claude/skills/rook-loop/` | the briefs in `briefs/`, this roster, the files in `results/`, the repo | none: it writes the answer (plan, decisions, issues) |
| audio-ml-researcher | this machine, a Claude Code subagent (general-purpose, sonnet) with its own context, its own WebSearch/WebFetch, no MCP connection; ran here on 2026-11-22 | stack-research, version 1, pasted in its brief | the public web through its own WebSearch/WebFetch tools; the file `briefs/audio-ml-researcher.md` (read, hash); write the file `results/audio-ml-researcher.md` | writes `results/audio-ml-researcher.md` · receipt: line 1 `receipt: sha256 <hash>` of `briefs/audio-ml-researcher.md`, recomputed by main |
| stack-researcher | this machine, a Claude Code subagent (general-purpose, sonnet) with its own context, its own WebSearch/WebFetch, no MCP connection; ran here on 2026-11-22 | stack-research, version 1, pasted in its brief | the public web through its own WebSearch/WebFetch tools; the file `briefs/stack-researcher.md` (read, hash); write the file `results/stack-researcher.md` | writes `results/stack-researcher.md` · receipt: line 1 `receipt: sha256 <hash>` of `briefs/stack-researcher.md`, recomputed by main |
| ops-researcher | this machine, a Claude Code subagent (general-purpose, sonnet) with its own context, its own WebSearch/WebFetch, no MCP connection; ran here on 2026-11-22 | stack-research, version 1, pasted in its brief | the public web through its own WebSearch/WebFetch tools; the file `briefs/ops-researcher.md` (read, hash); write the file `results/ops-researcher.md` | writes `results/ops-researcher.md` · receipt: line 1 `receipt: sha256 <hash>` of `briefs/ops-researcher.md`, recomputed by main |
| mobile-researcher | this machine, a Claude Code subagent (general-purpose, sonnet) with its own context, its own WebSearch/WebFetch, no MCP connection; ran here on 2026-11-22 | stack-research, version 1, pasted in its brief | the public web through its own WebSearch/WebFetch tools; the file `briefs/mobile-researcher.md` (read, hash); write the file `results/mobile-researcher.md` | writes `results/mobile-researcher.md` · receipt: line 1 `receipt: sha256 <hash>` of `briefs/mobile-researcher.md`, recomputed by main |
| docs-writer | this machine, a Claude Code subagent (general-purpose, opus) with its own context, no web access, no MCP connection; ran here on 2026-11-22 | watify-docs, version 1, pasted in its brief | read: `plan.md`, `AGENTS.md`, `docs/decisions-log.md`, `docs/adr/*.md`, `docs/plan/issues.md`, `results/*-researcher.md`, `briefs/docs-writer.md` (read, hash); write: the 13 files under `docs/` listed in its brief and `results/docs-writer.md` | writes the docs and `results/docs-writer.md` · receipt: line 1 `receipt: sha256 <hash>` of `briefs/docs-writer.md`, recomputed by main |

## The columns

- **Member:** a short name used in briefs and in the answer's source tags.
- **Where it runs:** the machine and the kind of worker. After the run, it says where it actually ran.
- **Skill it carries:** the skill's name and version, and how it gets there.
- **Access it needs:** each link, tool, file or account the job needs. Names of keys only, never a key.
- **Way home and receipt:** where the result lands, its shape, and the receipt that comes with it.
