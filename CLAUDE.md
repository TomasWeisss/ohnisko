# Branches and releases

- Commit all work directly to `dev`. No feature branches unless asked for.
- Never commit to `main`. It is only fast-forwarded to `dev`, and every push to it builds and publishes a release (`.github/workflows/release.yml`).
- Release only when the user asks for it, by fast-forwarding `main` to `dev`, without a merge commit:

  ```
  git push origin dev dev:main
  ```

  The workflow creates the release's tag. When it has finished, run `git fetch --tags`, so that builds made here get the right version name.
