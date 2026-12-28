# Changelog

Notable changes to WristSpan. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Each release's section is published as its GitHub release notes.

WristSpan is in beta. Versions before 0.20 are listed on the [releases page](https://github.com/diode02/wristspan/releases).

## [Unreleased]

### Added

- **Open watch screens by voice.** With voice takeover on, "Check sleep", "Check the weather", "Check heart rate", "Broadcast heart rate", "Turn on flashlight" and "Start navigation" open that screen on the watch. "Start a run", "Start a trail run", "Open hike", "Start a walk" and "Open strength" open the activity's start screen.

### Fixed

- Repeating what someone said ("She said add milk") or talking about the past ("I set a timer yesterday") could be taken as a command. WristSpan now ignores these more reliably.

## [0.25] - 2026-12-26

### Added

- **Hands-free finish.** With voice takeover on, WristSpan stops listening when you stop talking, so you no longer have to press the dial. If nobody speaks, it stops after 10 seconds.
- **Results on the voice screen.** Results such as "Added: milk, eggs" now appear on the watch's voice screen, usually within a few seconds, instead of as a notification after its loading screen. Pressing the dial still works as before.
- The Inbox shows a card when "Answer the voice button" is switched off, with a button to turn it back on.

### Fixed

- With voice takeover on, using the voice button during a workout closed the COROS app. While an activity is open on the watch, WristSpan now leaves COROS running, and COROS answers its own voice commands.

## [0.24] - 2026-12-23

### Added

- **Repeating watch alarms by voice.** "Set an alarm for 7 every weekday" or "Wake me at 9 on weekends" sets a repeating alarm on the watch.

### Fixed

- "Set an alarm for 8.30 tomorrow" sometimes set nothing; alarms for today, tonight and tomorrow are now understood reliably, and the same request gets the same answer.
- After an update, WristSpan reconnects to the watch on its own instead of waiting until you open it.
- "Set an alarm for Wednesday at 7" set an alarm for the next morning instead. The watch only takes one-off alarms for the next 24 hours, so WristSpan now sets nothing and tells you why on the watch and in the Inbox.

## [0.23] - 2026-12-21

### Added

- **Status screen.** A status icon next to Settings turns amber or red when something needs attention, and one banner names the most important problem. The Status screen checks Bluetooth, the COROS app, the watch link, the Groq key, the watch voice button, notifications, battery use and Do Not Disturb access, each with a one-tap fix. It can also send a test notification to the watch, retry the connection without waiting, copy a status summary for bug reports, and open a prefilled bug report.
- WristSpan can ask Android to let it run unrestricted in the background (new permission: `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), and can see whether the COROS app is installed.

### Fixed

- If the phone's battery manager stops WristSpan, Android now restarts it and it reconnects to the watch by itself.
- WristSpan warns when its notifications are off, because it then can't tell you that voice takeover paused.
- Voice takeover no longer says "Install Shizuku" when a Shizuku variant under another name is already running.

### Changed

- WristSpan only listens for the system's own Bluetooth on/off broadcasts.
- The Groq warning on the home screen is replaced by the status banner, and **Connection details** moved from Settings to the Status screen.
- **Settings is reorganized:** the watch connection comes first, then Transcription, Watch voice button, Do Not Disturb, Background (battery) and About. Labels are plainer ("Answer the voice button", "Match the watch's Do Not Disturb"), explanations are shorter, DND check intervals sit under **More options**, and About links to bug reports and the source code.
- **Inbox shows what each recording did**, such as "Timer on watch: 5 min", "Already on your shopping list" or "Saved as a note", and "Processing…" while Groq is still working. Before, most of these read "No action taken".
- The home screen is tidier: no repeated "Voice Inbox" and "Shopping list" headings, no "Heard:" line in Shopping, the Shopping tip only appears when the list is empty, and the recording menu keeps just Share and Delete.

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

[0.25]: https://github.com/diode02/wristspan/releases/tag/v0.25
[0.24]: https://github.com/diode02/wristspan/releases/tag/v0.24
[0.23]: https://github.com/diode02/wristspan/releases/tag/v0.23
[0.22]: https://github.com/diode02/wristspan/releases/tag/v0.22
[0.21]: https://github.com/diode02/wristspan/releases/tag/v0.21
[0.20]: https://github.com/diode02/wristspan/releases/tag/v0.20
