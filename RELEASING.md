# Release procedure

Use a development branch and pull request for every release. Never commit or push release work
directly to `main`.

## Release naming

Choose the version and descriptive name once. Use them in these exact forms:

- pull-request target: `main`;
- pull-request title: `NAME` only, without the version;
- first heading in the pull-request body: `## NAME`;
- changelog heading: `VERSION — NAME — DATE`;
- GitHub release title: `VERSION`;
- first heading in the GitHub release notes: `## NAME`.

For example, the PR title is `Released Move Finality Guard`, its body begins with
`## Released Move Finality Guard`, the changelog heading includes
`0.1.5 — Released Move Finality Guard`, and the GitHub release title is `0.1.5`.

The Maven project version and Git tag also contain only `VERSION`.

## Prepare the release branch

1. Start from the released `main`, then make and verify the intended changes on a development
   branch. A branch that predates the last release instead merges the released `main` into itself,
   resolves the conflicts, and re-runs both suites before the release preparation below.
2. Set the Maven project version in `pom.xml`. That is the only place to edit: the app reads its
   own version from `version.properties`, which Maven filters from the project version.
3. Add a dated changelog entry headed `VERSION — NAME — DATE`, and point the README's
   current-release link to it. The anchor drops the dots and the em dash, and doubles the
   separators, for example `CHANGELOG.md#016--touch-move-and-release-guards--2026-09-22`. Check
   that the link resolves.
4. Update `tasks.md` with the release scope, verification, and remaining manual/publication work.
5. Pin the version in Java and Playwright coverage:
   `TestOtbChessServer.testAppVersionComesFromFilteredResourceNotFallback` and
   `tests/e2e/version.spec.ts`, whose test name carries the version too. `git grep` the previous
   version to catch any other pin. Verify `/api/version` and the visible version on both the lobby
   and board pages.
6. No launcher edit is needed: `start.bat` serves whatever branch `OTB_TEST_BRANCH` names, falling
   back to its first argument and then to the default `fixes-and-improvements`. When the release
   branch is not the default, run it as `start.bat <release-branch>` (or set `OTB_TEST_BRANCH`) in
   step 1 of the manual test below.
7. Run the full Java suite. Run the full Playwright suite for gameplay, shared state, or common UI
   changes; focused Playwright coverage is sufficient for isolated release metadata after the
   affected behavior has already passed the full suite.
8. Rebuild the packaged jar and verify it reports the prepared version.
9. Commit and push the release branch, then open or update the PR against `main`. Set its title to
   `NAME` only, without the version, and begin its body with `## NAME`.

## Manual test and publish

1. Run `start.bat <release-branch>` to fetch the pushed release branch into the stable worktree
   (plain `start.bat` serves the default branch). Verify the version and the changed user journey
   manually before merging.
2. Merge the PR into `main` only after automated and manual verification pass.
3. Verify the full merge commit SHA on `main`. Check that `VERSION` is unused locally and on
   GitHub. Create an annotated tag at that SHA and push only that tag. It is permanent from
   first push, even in draft. Never move, delete, recreate or reuse it. Compare the GitHub
   tag object and underlying commit with the local tag and verified merge commit. Stop on
   any failed check or mismatch without overwriting tags.

   Keep immutability enabled. Create the release against the existing tag with
   `gh release create VERSION --verify-tag`, using `VERSION` as the title and the matching
   changelog entry starting with `## NAME` as the notes. If attaching files, add `--draft`,
   upload and verify them all before publication. Publication locks the assets. Never edit
   or delete a published release or its files.

   Daniel decides whether a name error is minor. If so, keep the tagged name everywhere.
   Other draft-only text can be corrected. A substantive fix to tagged files or published
   assets takes the next unused version. For an abandoned candidate, delete only its
   unpublished draft if present, keep the tag and record the version as unreleased in
   [CHANGELOG.md](CHANGELOG.md). Never publish, deploy or archive it.
4. Deployment is separate from source publication: the host keeps serving the previous build until
   it is updated. Move the production checkout (`/Users/chess-server/Claude/otb-chess` on the iMac)
   to the new tag, rebuild, and restart the app daemon using
   [SETUP.md §12](SETUP.md#12-deploying-updates) — the restart needs an administrator password
   because the daemon is installed system-wide, unless the operator has the scoped grant described
   there. Then verify the live health endpoint, version, and a two-player flow. A restart ends
   running games, so deploy when the site is idle.
5. Add no commit to the release branch after the merge, and report publication and deployment in
   the conversation instead of `tasks.md`: a commit made after the merge is on no release and
   keeps the branch from being deleted.
6. Deleting the release branch is not part of this procedure. It is a manual task after the
   release, done by hand when the branch is no longer needed.
7. Start the next development branch from the newly released `main`. When it replaces the default
   testing branch of `start.bat`, change that default in `start.bat`, `TestWindowsLauncher`, the
   README, this file, `CLAUDE.md` and `AGENTS.md` in the same commit.
