# Project instructions

<!-- general part: begin (master copy: dlbbld/chess-project-administration, agent-instructions/general.md) -->
## General rules for the chess projects

This part is the same, word for word, in kbnk, krk-and-kqk and otb-chess, on every working
branch. Its master copy is `agent-instructions/general.md` in the private repository
dlbbld/chess-project-administration. Change it only there, with Daniel's approval, and then copy
it unchanged into the three repositories. The section after this part holds what belongs to this
repository alone, including any exception to a general rule, stated explicitly.

### Instruction files and memory

- This file holds every instruction for this project, or names the document that holds it, for
  Codex and Claude Code alike. `CLAUDE.md` only imports this file and says to read it in full if
  the import fails.
- Add or change this repository's rules in its own section of this file. A rule that exists only
  in one assistant's memory or in another instruction file is not a project rule.
- An assistant's own memory is not used for these projects; for Claude Code it was turned off on
  24 December 2026. Do not save anything there. Facts about one machine, such as where something
  is installed, belong in that machine's personal instruction files (see the next point).
  Findings, results and decisions belong in the repository's documents.
- Rules about one machine, such as how much of it background jobs may use, are not written into
  this repository. They are in the personal instruction files `~/.claude/CLAUDE.md` and
  `~/.codex/AGENTS.md` of each account that runs an assistant on that machine.
- Keep this file under 32 KiB: Codex silently truncates project instructions beyond that size.

### Working with Daniel

Work step by step with Daniel unless he has explicitly started an autonomous run (see
"Autonomous runs").

- Do what was asked, and nothing more: make only the changes Daniel requested. Applying a change
  to other places for consistency, rewording a phrase while editing, adding definitions or
  copying shared text must be proposed first. An approved list of corrections is exactly that
  list. Name further findings and wait for his word. In the closing message, name every change
  made.
- A question gets its answer first and no other action: no change in the repository and no run
  started. If the answer needs a check, say so in one line, run only that read-only check, then
  answer.
  Feedback or a correction also gets a reply, not a change in the repository. During long work,
  say in a line what each step found before starting the next.
- Before any work, restate the task and its deliverable in one sentence. If that is not what
  Daniel asked, ask. This includes his spoken rule ideas: state the exact reading first.
- If an instruction is open or ambiguous, ask before acting. Do not pick an interpretation and
  run with it.
- Do not choose goals or reimplement something the project already has unless Daniel asks for it.
- Within the task Daniel gave, small, isolated experiments need no prior agreement, also when
  they optimise, as long as they leave what is adopted (a method, a program), its definitions and
  the project's goals unchanged. Label them as experiments in chat, in file names and in commit
  messages. This is the one exception to doing only what was asked.
- Install a tool the work needs directly (Homebrew, pip into the project `.venv`, cargo, npm) and
  say what was installed. This does not cover account sign-ins or anything needing Daniel's
  password.
- "Stop", "don't continue" or "don't schedule" for a reviewer, method or run means stop every
  process for it at once, then confirm what was stopped. Never start, resume or complete a
  stopped reviewer or method unless Daniel names it. When an instruction could mean "now" or
  "after it finishes", ask before spending his quota.
- Daniel's personal remarks in chat are context only. Never put them into any committed or
  published file. When recording something he dictated, record the substance and leave personal
  asides out.

### Autonomous runs (only when Daniel starts one)

The rules of this section apply **only to an autonomous run**: one Daniel has explicitly started,
for example with "run autonomously" or "go on for a few hours and see what comes out". In such a
run two rules give way to this section: "If an instruction is open or ambiguous, ask before
acting" and "Before any work, restate the task". Every other rule of this file still applies, in
particular the rules on `main` and releases. Where a rule needs Daniel's request or word, record
the point as an open question for him and continue with other work.

Keep going without asking, and confirm your own course:

- before each new direction, restate the run's goal and check that the step serves it;
- do not change the goal itself, for example from writing a method down to optimising it; record
  such a change as an open question for Daniel instead;
- keep to "One definition for one thing" for every definition, tool and figure.

A run ends when Daniel says stop, when its goal is reached, or when there is genuinely no way
forward: a hard external blocker (a permission or paid resource only Daniel can give) or a
change of the project's direction. A failed attempt or a solved step is no reason to stop before
that: record the failed attempt and form the next one from what it taught. An improvement beyond the run's goal is noted as an open question for Daniel and not
pursued.

- Never end a turn with "want me to run that?" or "say go and I'll...". Run it.
- If a direction is genuinely ambiguous, choose the most promising option, state the choice in
  one line and proceed. Daniel redirects later.
- Use background tasks for long runs and chain the next step immediately.
- Reporting is not stopping. Report findings as a side effect of working, never as a substitute
  for it. A finished milestone, a clean commit or a written report is no reason to hand back.
  Writing "next up is X" means start X now.

### One definition for one thing

- Every concept has exactly one definition, in one appropriate place. Every other document refers
  to that definition instead of restating it. The repository section names where this project's
  terms are defined, if it keeps such a document.
- Terms are added or renamed only by Daniel. When a new term is needed, suggestions are welcome,
  but Daniel must approve the term before it is used. A term holds throughout the branch, has one
  definition and is unambiguous.
- Before writing a definition, a checker or a tool, search the repository for the existing one
  and reuse it. If it seems to need changing, ask Daniel first. Never redefine silently in a new
  document. If several definitions of one concept are found, stop and report it as a defect.
- A method here is a chess playing method. Methods are separate and independent. No method uses
  code of another method; only genuinely independent code (the rules of chess, a shared checker,
  definitions kept in one place) is shared.
- State with every figure whose rules and configuration it measures: a method as written, a
  draft, an experiment or exact computer play. A figure measured in another configuration is
  stale; re-derive it before quoting it. Never present a measurement of one's own rules as a
  property of a named method. Withdraw a counterfactual figure that has no control, or make it
  measurable. Where possible, measure a fact and its counterfactual in one run, so both come from
  the same build. Cross-check totals: rows that do not add up to the stated population reveal an
  error.

### Checking results before quoting them

Be self-critical and self-test (Daniel, 2026-08-04): do not assume that something works; check it
before saying so.

- When a result is surprising, very good or very bad, assume a measurement bug first and go
  looking for it.
- Check that a test has positive cases. A cross-check where every case is negative proves
  nothing; count the positives before believing "0 disagreements".
- Read warnings, not only errors: a filter such as `grep '^error'` hides the warning that names
  the bug.
- State uncertainty plainly. "I don't understand why this move" is useful to Daniel; silently
  encoding around it and reporting a percentage is not.
- Distinguish *recognised* (a predicate exists), *encoded* (a policy plays it) and *proven* (the
  check passed and its artifact is committed).
- Never present sample statistics as population censuses; name the sample.
- A "fix" claim needs a committed regression case, not a passing rerun.
- Before repeating any bound or theorem from the documents, verify what its check actually
  targeted.
- When a committed claim turns out wrong, say so at once. Correct it in place, editing the
  original claim instead of appending, once Daniel agrees or when it is part of work he asked
  for.
- Frame threshold metrics as such and explain them; do not spin them.

### Chess positions and lines in chat

- Give every position shown to Daniel as FEN, unprompted, never only as prose such as "king a1,
  queen b1". Generate it with a tool, the project's own where it has one, never by hand. Put the
  bare FEN alone in its own code block, without a "FEN:" label, so it pastes straight into a
  board or engine.
- Every move or line shown to Daniel is a complete PGN, generated by a tool, with headers and the
  starting FEN, never truncated with `...`, both sides of any comparison. Test before sending:
  could he paste this block into Lichess and see exactly what is described?
- Name the pieces by the names this repository defines, such as "the black king", "Black's king"
  or "our king". Never write "his king", "his file", "his rank", "his side" or "beside him", in
  replies, commit messages, documentation and code comments alike.

### Commits and pushes

- A working branch is a development branch named in the repository section. A repository may
  have more than one; work is committed and pushed on the one it belongs to.
- Commit every finished, checked piece of requested work without being asked: your own files
  only, staged by name (`git add <paths>`, never `git add -A`), one commit per verified change.
  Daniel says "show me first" when he wants to approve a draft before it is committed, and
  "commit now" for unfinished work. When the task ends, nothing of your own is left uncommitted:
  if something is unfinished or unapproved then, ask Daniel whether to commit or discard it.
- Push every commit straight away, without asking (Daniel, 2026-12-23), to the working branch
  it belongs to: fetch first, rebase only your own unpushed commits, and push.
- Commit under Daniel's name, as in the repository's history, with a co-author line for the
  assistant.
- Do not report that work was pushed to the working branch, or that it is not on `main`
  (Daniel, 2026-12-25). Both are standing rules. Mention it only when something is different:
  work that is not committed or not pushed, or that landed somewhere else.
- "Publish" in chat means: commit the completed, in-scope changes and push them to the working
  branch, without asking for another confirmation. A release, archival deposit, manuscript
  submission or readiness announcement requires an explicit request for that action.
- Open pull requests only when Daniel asks.
- Keep commit messages concise: a short imperative subject, and a body only for non-obvious
  design decisions, migrations or rule semantics. Leave out routine test results and PR-style
  summaries.
- Scratch work goes in the session's scratch folder, never the repository. Commit the data that
  committed scripts read, unless the repository section keeps that data outside.

### Checkouts

- Each machine has one main checkout per repository for development. It stays on one working
  branch, and a session never switches its branch.
- A session whose work belongs to that branch and that finds the checkout clean works there, and
  leaves nothing uncommitted, untracked, stashed or unpushed.
- A session that finds other sessions' unfinished changes there does not add to them, and a
  session whose work belongs to another working branch does not switch. Either makes a worktree
  of its own at the tip of its working branch (`git worktree add --detach`), commits there,
  pushes to that working branch without creating a new branch, and removes the worktree once its
  work is pushed.

### `main`, version tags and releases

`main` is the permanent branch that every release is merged into and tagged on, and the GitHub
default branch. A release is prepared only when Daniel asks for it. His request is the approval;
the repository section names the procedure.

- Never commit or push directly to `main`. All changes, including documentation and post-release
  records, reach `main` through a pull request from a working branch. This also prohibits
  pushing another branch's HEAD directly to `main` (for example `HEAD:main`).
- Never delete `main`, locally or on GitHub, never force-push to it, and never change the GitHub
  default branch away from it. This holds even when every commit on `main` is contained in
  another branch. A request to clean up, or to keep only the active working branches, does not
  include `main`.
- Never disable, weaken, remove or otherwise change branch protection or repository rulesets
  without Daniel's explicit, separate authorization naming the repository and intended change. A
  rejected push never authorizes changing these protections.
- Version tags are annotated and permanent from their first push, even in draft. Never move,
  delete, recreate or reuse one. Never edit or delete a published GitHub release or its files.
- A branch or default-branch exception needs Daniel's explicit, separate authorization, naming
  this repository and the operation. A general "clean up", an approval given for another
  repository, or a yes to a question that bundles several steps does not count. Ask about such a
  step on its own, never as the default answer, and wait. The autonomy rules do not cover these
  operations.
- Before proposing to delete any branch, list every branch with its full commit ID and what it is
  for. `main` is never on that list.
- If `main`, the default branch or a version tag is found missing or changed, stop, change
  nothing and report it. The restore point is the commit that GitHub's branch activity log
  records before the deletion, never a local branch, which may be stale.
<!-- general part: end -->

## Rules for this repository

### Working branches

- The working branches are `advice` and `jadoube`.
- In `RELEASING.md`, "release branch" means the development branch being released.

### Testing policy (non-negotiable)

Every feature or behavior change ships with tests at BOTH levels, in the same commit:

1. **In-app unit tests (Java)** — `src/test/java/...` (e.g. `TestGameSession`, `TestArbiterEngine`,
   `TestGameRoom`): pin the session/engine logic, messages, counters, result types.
2. **End-to-end tests (Playwright)** — `tests/e2e/*.spec.ts`: pin the user-visible flow through the
   live client — arbiter messages on BOTH boards, button states, panels, result score/reason.

Long e2e runtimes are explicitly acceptable when the change has behavioral risk, but use judgment:

- Run the full `npx playwright test` suite for changes that can affect game flow, server/client
  state, board synchronization, clocks, restoration, claims/offers, result handling, or shared UI
  plumbing.
- For wording-only changes or tightly scoped low-risk edits, run focused unit/e2e coverage for the
  touched behavior instead of the full e2e suite. Do not spend minutes on the full browser suite
  just because a message string changed.
- When a bug comes from a user-reported journey, the regression e2e must replay that journey
  literally. Run broader e2e only if the implementation touches code with plausible side effects.
- Before finishing, state which tests were run and why that scope was sufficient.

### Workflow

- The e2e suite runs its own server on dedicated ports 18080/18081 — the user's dev server on 8080
  (`start.bat`) keeps running during test runs and must not be killed. The suite tests the
  packaged jar: rebuild (`npm run build:server` or `npm run e2e`) after Java changes; static
  files (HTML/JS/CSS) are read from disk and need no rebuild. If e2e results look stale, check
  for a leftover java process listening on 18080 and stop it.
- `start.bat` fetches and serves the latest pushed commit of the testing branch from the
  `..\otb-chess-stable` worktree for manual testing before PR merge. The branch comes from the
  `OTB_TEST_BRANCH` environment variable, else the first argument, else the default set in
  `start.bat`; release preparation sets it instead of editing the launcher. A failed
  fetch stops startup; uncommitted edits never reach it. `start-dev.bat` runs the working tree as-is.
- Exception to the general rules under "Checkouts": Do not work in this working tree at the same
  time as another agent; sequential use only.
- `tasks.md` is the live-planning source of truth: record completed work there (check items in
  place, don't delete). This is a standing request and part of every piece of work.
- Follow `RELEASING.md` for releases. Target the PR at `main`, title it with `NAME` only, and begin
  its body with `## NAME`. Use `VERSION — NAME — DATE` for the changelog heading, title the GitHub
  release with `VERSION` only, and begin its notes with `## NAME`.

### Other exceptions to the general rules

- Test cases are added and changed with the behaviour they pin, without asking first.
- The general rules on methods and policies have no object here.
- The FIDE texts, the key file and the spend file are never committed.
- Exception to the PGN rule under "Chess positions and lines in chat": a journey with events that
  are not legal moves (a touch, a release, an illegal attempt, a clock press) is given as numbered
  steps from a starting FEN instead of a PGN.

### Runs that reach the real model

- A run that reaches the real model (for example `OTB_ADVICE_TRIAL=real`, or a server with advice
  switched on and a key) needs Daniel's word each time, also in an autonomous run, and is never a small
  experiment. Runs with the free stand-in are unrestricted.

### The production checkout

- The production checkout on the live host is not a checkout for development. It is changed only
  by the deployment procedure of `SETUP.md`, never edited or committed in.
