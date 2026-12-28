# Development

## Setup and checks

Use JDK 17, Android Studio or Android command-line tools, Android SDK Platform 35, and Build Tools 35.0.0. Node.js 18 or later is only needed to install and test the Git hooks.

```sh
sdkmanager "platforms;android-35" "build-tools;35.0.0"
npm ci
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The Gradle tasks match the [Android workflow](../.github/workflows/android.yml). The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Unit tests use synthetic data; they do not need a phone or Groq key. A desktop Java or manual APK build does not verify Android’s API surface or lint.

The pre-commit hook checks the staged diff and rejects common credential and artifact patterns. The commit-message hook checks Conventional Commit subjects, for example `fix(android): handle missing Groq key`. Run `npm run test:hooks` after changing the hooks. They are local guardrails, not a substitute for review or CI.

## Update an installed build

Confirm which WristSpan build profile is installed, then build with the **same application ID and signing key**. For a debug install originally built with the optional `wristspanSideBySide` property, pass `-PwristspanSideBySide=true` to Gradle again. Do not change the default application ID or namespace just to install an update. Use the runtime application ID for content-provider authorities.

For an install that used a custom debug keystore, point the build to that existing file through `WATCH_VOICE_KEYSTORE`. If needed, use `WATCH_VOICE_STORE_PASSWORD`, `WATCH_VOICE_KEY_ALIAS`, and `WATCH_VOICE_KEY_PASSWORD` through the local environment, never in the repository.

Before installing, compare the APK’s identity and signing certificate with the installed build. Use `adb install -r` only for a matching, authorized update. Stop on a signature mismatch. Uninstalling or clearing data can erase recordings, shopping items, and settings. See [device verification](verification.md).

## Publish a public APK

The public release uses `dev.watchvoice.wristspan.release` and a dedicated
signing key. The legacy and side-by-side debug identities are unchanged.
Keep the same public app ID and key for every release, raise `versionCode` for
each release, and set `versionName` to the exact tag without the leading `v`.

1. If the voice prompt, actions or model changed, run the full [voice command tests](#voice-command-tests) on Groq.
2. Add a section for the version to [CHANGELOG.md](../CHANGELOG.md), raise `versionCode` and
   `versionName`, and merge the reviewed release commit into `main`. The release fails if
   the changelog has no section for the tag.
3. Push a version tag for that commit, for example `git tag -a v0.19 -m "WristSpan v0.19"`
   followed by `git push origin refs/tags/v0.19`.
4. Watch the [release workflow](../.github/workflows/release.yml). It runs
   tests and lint, signs and verifies the APK, and publishes it and its SHA-256
   checksum on GitHub Releases, with the changelog section as release notes. Normal branch builds do not publish.

The workflow uses repository secrets `WRISTSPAN_RELEASE_KEYSTORE` (base64 of
the PKCS12 key file) and `WRISTSPAN_RELEASE_PASSWORD`, plus repository variable
`WRISTSPAN_RELEASE_CERT_SHA256` (lowercase, without colons). The alias is
`wristspan-release`. Never commit signing material or replace the key for an
existing release line. Keep an encrypted backup of the keystore and password
separate from GitHub; GitHub secrets cannot be retrieved after upload.

## Voice command tests

To add or change a voice command:

1. If the watch needs a new code, capture it first (see [COROS protocol](coros-protocol.md)). Never guess codes.
2. Add phrases to `voice-commands.json`: several that should work, some near-misses that should do nothing, and a few tagged `heldout`.
3. Change the code or the prompt, then run the normal checks and `scripts/voice-eval.sh local`. Compare the score with the one before your change.
4. Try it once on the watch.
5. When the prompt is settled, run the 25 key phrases on Groq, which is what the app uses: `scripts/voice-eval.sh --key`.
6. Before a release, run `scripts/voice-eval.sh` until it reports nothing left to test and no wrong phrase.

`app/src/test/resources/voice-commands.json` lists phrases and the decision each should lead to. Add a phrase there whenever a command goes wrong, reworded if it contains anything personal. The clock in these tests is Monday 2026-12-21 14:05. Two tests use the list:

- **Decision to watch message**, on every build. `VoiceCommandWatchTest` checks the Inbox text and the exact bytes for the watch against `voice-commands-watch.txt`. After an intended change, run it with `UPDATE_WATCH_MESSAGES=1` and review the diff.
- **Phrase to decision**, on request. `scripts/voice-eval.sh [models] [only phrases matching this regex]`, for example `scripts/voice-eval.sh groq-20b weather`, sends the phrases to a real model with the app's own prompt, schema and parser. It reports wrong actions, missed commands, time and tokens, and fails if any phrase is wrong. It needs an API key in `GROQ_EVAL_KEY` or in the gitignored file `local/keys/groq-eval`, never in Git. Test the model the app uses; `voice-models.json` lists it, and another one belongs there only when we consider switching.

`scripts/voice-eval.sh local` runs the app's model on your own computer instead, with no key, no limit and no network. A full run takes about two minutes on an M3 Pro. It uses the same model as Groq but different software, so answers can differ: use it for everyday work, and check on Groq before a release. To set it up:

1. `brew install llama.cpp`
2. Download `gpt-oss-20b-MXFP4.gguf` (12 GB) from [ggml-org/gpt-oss-20b-GGUF](https://huggingface.co/ggml-org/gpt-oss-20b-GGUF) into `~/Library/Caches/wristspan-models`, and compare its SHA-256 with the one on that page. `VOICE_EVAL_GGUF` can point to another place.

The script starts the model, listens on this computer only, and stops it when the test ends. The model needs about 14 GB of free memory.

Run the evaluation after changing the prompt, the actions or the model. `VOICE_EVAL_REPEAT=3` asks each phrase three times, because models don't always answer the same way. Groq's limits are per organization, so a key from the same organization as the app's key uses up the app's daily allowance.

Each answer is saved in the gitignored folder `local/voice-eval`, so running the same command again continues instead of starting over:

- An answer counts only for the exact request that produced it. Changing the prompt, the schema or the model makes every phrase run again, because one sentence can affect any command. Adding phrases runs only the new ones, and correcting an expected result sends nothing. `VOICE_EVAL_FRESH=1` ignores saved answers.
- Phrases that failed before run first, then new ones, then the rest.
- On Groq a run stops after 3 new failures (`VOICE_EVAL_MAX_FAILURES`, 0 for no limit) or when 5 requests are left for the day (`VOICE_EVAL_RESERVE`), and says when enough will be back. The free plan's 100 requests a day refill gradually, about one every 15 minutes.

Settle the prompt with `local` first, since each change restarts the list on Groq. Add a phrase only if it tests something the list doesn't cover yet.

A phrase can fail on your computer and pass on Groq; on 2026-12-28 two did. Judge such a phrase by Groq, and don't change what the list expects just to make a run pass.

Phrases tagged `heldout` measure how a model does on new wording. The report gives their score but hides which ones failed; don't copy them into the prompt.

These tests cover neither speech recognition nor what the watch displays.
