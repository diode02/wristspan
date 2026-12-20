# Changelog

Notable changes to WristSpan. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Each release's section is published as its GitHub release notes.

WristSpan is in beta. Versions before 0.20 are listed on the [releases page](https://github.com/diode02/wristspan/releases).

## [0.21] - 2026-12-20

### Added

- **Watch timers by voice.** With voice takeover on, say "Set a timer for 10 minutes" and press the digital dial: the watch starts its own timer. Timers run from 1 second to just under 24 hours.
- While you speak, the watch shows **Press the dial to finish**.

### Changed

- With voice takeover on, the watch keeps listening until you press the dial, up to 30 seconds, instead of stopping after about 8 seconds.
- COROS is stopped again during long recordings, so it can no longer interrupt them with "try again".

## [0.20] - 2026-12-20

### Added

- **Voice takeover** (optional, off by default): stops the COROS app from answering the watch's voice button, so there is no "Sorry, try again" or automatic second listen. Needs Shizuku. Settings → Watch & modes walks you through the setup.
- A notification when voice takeover is on but can't work, for example because Shizuku stopped after a restart.
- WristSpan reconnects after the phone restarts if you left it connected.
- Settings shows the installed version.

### Changed

- WristSpan is now licensed under the GNU General Public License v3.0 or later.

[0.21]: https://github.com/diode02/wristspan/releases/tag/v0.21
[0.20]: https://github.com/diode02/wristspan/releases/tag/v0.20
