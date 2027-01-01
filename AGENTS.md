Don't add tests unless I request it.
Don't update README unless it's necessary.
Assume greenfield and don't write migration code unless stated otherwise.
No comments unless the code truly can't explain itself; prefer making it self-explanatory.
Use nix fmt; don't run treefmt directly. Leaving unrelated formatting changes is fine.
Don't read other sessions unless asked otherwise.
If the worktree is dirty, say so and offer to commit before editing.
Prefer a code that's *simply elegant*

## android/

Use nix develop .#android with gradle instead of gradlew.
Prefer cloning the source of a dependency at a tag instead of digging through the gradle cache.
The src of a lib you're looking for might be present in /tmp already.
