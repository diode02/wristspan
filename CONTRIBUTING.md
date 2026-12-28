# Contributing

Issues and pull requests are welcome.

## License of contributions

WristSpan is licensed under the [GNU General Public License v3.0 or later](LICENSE). By submitting a contribution, you agree that it is licensed under the same terms.

Sign off each commit to certify the [Developer Certificate of Origin](https://developercertificate.org/), which states that you wrote the change or otherwise have the right to submit it under this license:

```sh
git commit -s
```

This adds a `Signed-off-by: Your Name <you@example.com>` line to the commit message.

## Before you open a pull request

- Follow [AGENTS.md](AGENTS.md) and [Development](docs/development.md) for setup, checks, and commit message style (Conventional Commits).
- Run `./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`.
- If you change how voice commands are understood, add phrases and run the [voice command tests](docs/development.md#voice-command-tests).
- Keep keys, recordings, transcripts, Bluetooth captures and device identifiers out of commits. Use synthetic test data.
