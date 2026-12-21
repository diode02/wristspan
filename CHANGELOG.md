# Changelog

Notable changes to WristSpan. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Each release's section is published as its GitHub release notes.

WristSpan is in beta. Versions before 0.20 are listed on the [releases page](https://github.com/diode02/wristspan/releases).

## [Unreleased]

### Fixed

- If the phone's battery manager stops WristSpan, Android now restarts it and it reconnects to the watch by itself.
- Settings warns when notifications are off, because WristSpan then can't tell you that voice takeover paused.
- Voice takeover no longer says "Install Shizuku" when a Shizuku variant under another name is already running.

### Changed

- WristSpan only listens for the system's own Bluetooth on/off broadcasts.

## [0.22] - 2026-12-21

### Added

- **Watch alarms and reminders by voice.** With voice takeover on, "Set an alarm for 7 am" sets a one-off watch alarm, and "Remind me at 5 pm to call mum" or "Remind me in 20 minutes to check the oven" opens the watch's reminder screen to confirm. Without a time, the watch shows its own hint and nothing is set.
- **Results on the watch.** With voice takeover on, results that have no watch screen of their own, such as "Added: milk, eggs" or "No supported action found", arrive as a WristSpan notification on the watch once its voice screen closes (about 7–8 seconds after you press the dial).

### Changed

- Shopping understands lists and everyday wording: "Add milk, eggs and bread" adds three items, and "We need bananas" works too.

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

[0.22]: https://github.com/diode02/wristspan/releases/tag/v0.22
[0.21]: https://github.com/diode02/wristspan/releases/tag/v0.21
[0.20]: https://github.com/diode02/wristspan/releases/tag/v0.20
