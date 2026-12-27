# Branches and releases

- Commit all work directly to `dev`. No feature branches unless asked for.
- Never commit to `main`. It only gets merges from `dev`, and every push to it builds and publishes a release (`.github/workflows/release.yml`).
- Release only when the user asks for it. Always with a merge commit, so that releases show in the history:

  ```
  git switch main && git pull && git merge --no-ff dev && git push
  git switch dev && git merge --ff-only main
  ```

  The last line keeps `dev` on top of the release, so that its builds get the right version name.
