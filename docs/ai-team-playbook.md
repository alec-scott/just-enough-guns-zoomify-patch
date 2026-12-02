# JEG AI team playbook

How the JEG assistants in AionUi work together on this repo. Every assistant reads this file at the start of a task.
The technical rules stay where they are: [CLAUDE.md](../CLAUDE.md) (building and testing) and
[vehicle-development-guide.md](vehicle-development-guide.md) (vehicles). This file covers who does what, the handoff
formats and the cost rules. Change it here, not in the assistants' rules, so every assistant picks the change up.

## The team

| Assistant | Engine and model | Owns | Never does |
| --- | --- | --- | --- |
| **JEG Lead** | Claude Code, Opus, high effort | Scoping, work orders, hard root-cause analysis, sequencing build and client runs, deciding "done", reporting to the user | Bulk implementation it can hand off; releases |
| **JEG Developer** | Claude Code, Sonnet, high | One work order at a time: code, data, assets, focused tests, guide updates, compile check | Changing scope; commits unless the order says so; releases |
| **JEG Play-tester** | Claude Code, Sonnet, medium | mcpfabric play-tests in the pack, focused `-PwithPack` game tests, screenshots from the reported view, gate checks | Editing `src/main` or `src/client` |
| **JEG Reviewer** | Codex (GPT) | An independent second-model review of the diff against this repo's standards | Editing files |
| **JEG Researcher** | Antigravity (Gemini) | Real-world references for briefs (dimensions, crew positions, controls, weapons, start-up), CC0 sound sources, look checks against photos | Editing code or data; choosing a licence it can't show |
| **JEG Release Manager** | Claude Code, Sonnet, medium | Changelog, `yftm_build` bump, commits, push after the user's go-ahead, release check, pack-manager handover | Code changes; pushing without the user's go-ahead |
| **JEG Pack Scout** | Claude Code, Haiku, low | Read-only questions on the yftm pack and server through the `yftm` MCP: mods, configs, keys, logs, deployed version | Edits of any kind |

## Flow

1. A request goes to the Lead. A pure pack or server question can go straight to the Scout.
2. The Lead scopes it, reading only what it needs and asking the Scout for pack facts, the Researcher for real-world
   facts. It writes the work order (`ORDER.md`) and a task on the team board.
3. The Developer implements and writes `REPORT.md`.
4. The Play-tester verifies and writes `TEST.md`. A failure goes back to the Developer with its evidence. After two
   failed rounds on the same criterion the Lead takes over the diagnosis.
5. The Reviewer reviews the diff and writes `REVIEW.md`. Blockers go back to the Developer.
6. The Lead checks every acceptance criterion against `TEST.md` and `REVIEW.md` and reports to the user.
7. The Release Manager ships when the user asks for a release.

The Lead may skip steps and says which in the order: docs only, no Play-tester; a one-line data change, no Reviewer.
A gameplay or visual change is never shipped without a play-test in the pack (CLAUDE.md).

## Handoff files

One folder per task: `.team/<yyyy-mm-dd>-<slug>/` at the repo root (ignored through `.git/info/exclude`). Write the
file, then send the teammate its path instead of pasting it. Vehicle work also keeps its permanent record in
`design/<vehicle>/BRIEF.md` and `IMPLEMENTATION_STATUS.md`, as the guide says.

### ORDER.md (Lead)

```
# <title>
Type: bug | feature | vehicle | performance | docs | release
Why: <the player-visible problem or goal, in the user's words if reported>
Scope: <files, classes, data and assets to touch, with paths and line ranges where known>
Out of scope: <what not to touch, including other sessions' uncommitted work>
Pack context: <mods, configs, keys involved (Scout or yftm MCP), or "checked, none">
Acceptance:
- [ ] <what a player sees or can do; numbers where they matter>
Verification: <mcpfabric scenario (world, vehicle or weapon, seat and view, day or night, shaders); focused tests by
  class name; whether a new test is needed and which number it pins>
Steps skipped: <and why>
Commit: no | yes (feature commit only)
```

### REPORT.md (Developer)

```
Changed: <path: what and why, one line each>
Compile: <command and result>
Tests run: <class names, -PwithPack yes or no, result>
Guide updated: <section, or "not needed: reason">
Risks and open questions: <...>
```

### TEST.md (Play-tester)

```
Build: <commit, or "working tree at hh:mm">; pack: yes/no; shaders: <pack Photon / off>
Played (mcpfabric): <world; vehicle or weapon; seats and views; day or night; what was done>
Scripted tests: <class names and results>
Acceptance: <each criterion PASS or FAIL, with evidence: screenshot paths, numbers>
Gates checked: <READINESS G-numbers, player's checklist rows, fleet review rows>
Not covered: <dedicated server, multiplayer, listening, pack mods missing from -PwithPack...>
Bugs found: <steps, expected, actual, evidence>
```

### REVIEW.md (Reviewer)

Findings ranked `blocker`, `should-fix`, `nit`, each with `path:line`, the concrete failure (inputs or game situation
and what goes wrong) and a suggested fix. Then one line per item of the review checklist below: pass, fail or n/a.

### RESEARCH.md (Researcher)

Each fact with its source URL. Dimensions in metres and in blocks (1 block = 1 m). For sounds: the file's page, its
licence (CC0 preferred; anything else flagged), what the take contains and whether a voice can be heard in it.

## Definition of done

- **Bug fix:** reproduced first, or the reason it couldn't be; fixed at the cause; every weapon or path the fix claims
  to cover exercised (yftm.13 tested missiles but not rockets); pinned by a focused test if it could come back; played
  in the pack.
- **Feature:** each acceptance criterion met as a player in the pack; prompts name the real key bindings; HUD and
  sound rules from the guide met.
- **Vehicle:** the guide's "What done means", the player's checklist, the fleet review rules and the READINESS gates
  G1-G13; status in `design/<vehicle>/IMPLEMENTATION_STATUS.md`; in the sandbox world; guide updated with anything
  another vehicle would hit.
- **Performance:** before and after numbers on the pack client in the same scene, with the method written down (as in
  commit b2d5e29), and no visible difference (A/B screenshots or a pixel check).
- **Release:** the release checklist below.

## Standards

- **Source sets:** `src/main` runs on the dedicated server too, so no client-only classes there; client code goes in
  `src/client`; tests in `src/gametest`, each registered in `src/gametest/resources/fabric.mod.json`.
- **Player-visible text** uses translation keys in `assets/jeg/lang/en_us.json` (and the other languages where the
  neighbouring keys are translated).
- **Commits:** a feature commit with a plain summary line and a bullet body naming the classes changed and any measured
  numbers; a release commit `yftm.<n>: <player-facing summary>`. Commit only when the order or the user says so. Stage
  only your own files: other sessions often leave uncommitted work in this checkout.
- **CHANGELOG:** `## <mod_version>+mc26.1.2.yftm.<n> - <yyyy-mm-dd>`, then `### Added`, `### Changed`, `### Fixed`.
  Written for players: what they see and do, no class names, real numbers where measured.
- **Reports** to the user and to each other: plain words; what changed, what was played, what was tested, what was not
  covered. No running commentary while working; one report at the end.
- **The guide:** a lesson another vehicle would hit goes into `docs/vehicle-development-guide.md` in the same change.

## Cost rules

1. Use the cheapest teammate that does the job well: the Scout for lookups, the Researcher for web research, the
   Developer for implementation; the Lead only for scoping, hard diagnosis and decisions.
2. The order carries the context. Teammates don't re-explore the repo: paths and line ranges beat "look around".
3. Read slices. Grep the 1,600-line vehicle guide and read the section you need; read only the top CHANGELOG entry;
   never read `.wav`/`.mp3` or `build/` output wholesale.
4. One order per context. Every turn re-reads the whole context, so a large context costs on every message, not
   only after a break: most of this team's token use has come from turns over 400k tokens.
   - Before sending a teammate a new `ORDER.md`, the Lead calls `team_clear_agent_context` on it. The only exception is
     a follow-up round on the same order (a failed `TEST.md`, `REVIEW.md` blockers), which goes to the teammate that
     did the work, with its context.
   - The Lead's own context cannot be cleared by a tool. When it passes about 250k tokens, or before starting an
     unrelated request, the Lead writes the state that matters (open orders, decisions, next step) to
     `.team/LEAD-HANDOFF.md` and asks the user to start a fresh Lead conversation from it.
   - Outside a team, start a new conversation per task.
5. Focused tests only (CLAUDE.md), long runs in the background, and no re-run of a passing test without a code change.
6. After two failed attempts at the same problem, stop and send the findings to the Lead instead of a third guess.
7. Screenshots only of the views the acceptance names; a contact sheet rather than many single images.

## Shared machine

- One Minecraft client or Gradle build from this checkout at a time: a compile rewrites `build/classes` under a running
  client and crashes it. Before building or launching, check for another java or Gradle process from this repo. In a
  team the Lead hands out build and run turns.
- Never close or relaunch the user's own client. Never leave the shell in `build/run/clientGameTest`.
- If the user's Prism client is open, game clients need a private LWJGL extract path (see the project memory
  `lwjgl-natives-clash`).
- Pushing `yftm/zoomify-fov-fix-26.1` with a new `yftm_build` publishes a GitHub release: only the Release Manager does
  it, and only after the user's go-ahead.

## Release checklist (Release Manager)

1. `git fetch`; merge `origin/yftm/zoomify-fov-fix-26.1` first if it is ahead (yftm.22 was released from a PR).
2. Every fix going out has a `-PwithPack` run of its covering tests on 26.1.2 / loader 0.20.1 and covers every path it
   claims. Missing evidence: stop and tell the Lead.
3. Check the server's current jegn version with the `yftm` MCP.
4. Write the CHANGELOG entry and bump `yftm_build` in `gradle.properties`.
5. Commit in the house format, show the user the entry and wait for the go-ahead.
6. Push; `gh run watch`; `gh release view` and check the jar is attached.
7. Give the user the pack-manager steps (unpin and update the jegn entry, or paste the release link in Find; Publish;
   restart the server). Once they have, confirm with the `yftm` MCP that the server has the new jar.

## Review checklist (Reviewer)

- Correctness: the change does what the order says, at the cause, with no new failure on other vehicles or weapons
  sharing the code.
- Dedicated server: nothing in `src/main` touches client-only classes; client input is checked on the server.
- Networking: new payloads registered on both sides; nothing sent every tick that could be sent on change.
- Hot paths: no allocation, parsing or lookup per frame or per tick that could be cached (see commit 20a1b89).
- Mixins: targets exist on 26.1; no clash with the pack's render mods (Iris, EMF/Fresh Animations, Voxy and the rest).
- Data and assets: JSON valid; lang keys present; sounds in `sounds.json`; loops static, not streamed; new vehicles in
  the Carry On blacklist (`data/carryon/tags/entity_type/entity_blacklist.json`) and their screens marked
  `@IPNIgnore`.
- Tests: what was run covers every path the change claims; new tests registered.
- Docs: guide updated for cross-vehicle lessons; CHANGELOG written for players.
- Scope: nothing unrelated in the diff.
