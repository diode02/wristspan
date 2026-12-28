# WristSpan

WristSpan is an unofficial Android companion for COROS watches. It captures voice recordings, adds shopping items from voice, can stop the COROS app from answering the watch's voice button and set watch timers, alarms and reminders by voice, and syncs Do Not Disturb on supported devices. It runs alongside the COROS app and is not affiliated with or endorsed by COROS.

WristSpan is in **beta**. It has been tested on a COROS APEX 4 with a Pixel phone. Please [report problems](https://github.com/diode02/wristspan/issues), including your watch model and Android version.

## Download APK

Get `WristSpan.apk` from the [latest GitHub release](https://github.com/diode02/wristspan/releases/latest). Open it on Android 13 or later and allow installation from your browser or file manager if prompted. Future releases can update this public build in place.

The public build installs separately from older Watch Voice and WristSpan debug builds. Those copies are not removed, and their data does not transfer automatically.

## Requirements

- An Android phone with **Android 13 or later**. Older versions can't install WristSpan.
- A COROS watch that is connected in the COROS app. Keep COROS installed and signed in; WristSpan shares its Bluetooth connection.
- A Groq API key for transcription and voice actions (see below).
- For voice takeover, and with it timers, alarms, reminders and results on the watch: [Shizuku](https://shizuku.rikka.app/).

| Android | Status |
| --- | --- |
| 12 and older | Not supported |
| 13 and 14 | Expected to work, not yet tested on a device. Watch DND sync is not available |
| 15 and 16 | Expected to work, including watch DND sync. Not yet tested on a device |
| 17 | Tested on a Pixel with an APEX 4 |

Every feature except watch DND sync uses only Android 13 APIs. DND sync needs Android 15 because older versions would change the phone's own Do Not Disturb instead of a WristSpan quiet rule.

**Keep both apps running.** Some phone makers stop background apps to save battery, which breaks the watch connection. Set battery use to **Unrestricted** for both WristSpan and COROS. On Samsung, also add both to **Never sleeping apps**. On Xiaomi, allow **Autostart** for both. On OnePlus, allow **App auto-launch** and turn off battery optimization. [Don't kill my app](https://dontkillmyapp.com/) has steps for other brands. Open WristSpan once after installing, or it won't reconnect after a restart.

**Shizuku** has to be started again after every phone restart unless the phone is rooted; WristSpan shows a notification when it's needed. On Xiaomi, turn on **USB debugging (Security settings)**; on OPPO and OnePlus with ColorOS, turn off **Permission monitoring** in developer options.

## Get started

1. Keep the watch connected in COROS. In WristSpan, open the gear, then **Transcription**. Use **Get a Groq API key** to open the Groq Console, then add the key to enable transcription and voice actions. **Check the key** verifies the saved key without sending audio or transcripts. If Groq rejects the key or cannot be reached, WristSpan shows the problem and still saves recordings.
2. In **Settings → Watch**, tap **Connect**, then hold the watch's voice button. Try “Shopping, we’re out of oat milk and bananas.”
3. Open **Shopping** to see the items. Tap a recording’s Shopping arrow to find its items, or use **Play** beside an item to hear the source. Ambiguous, negated, unsupported, or interrupted commands do not change the list.
4. Use **Select** or a recording’s menu to delete recordings. The recording and transcript are deleted, but linked shopping items and previously shared copies remain.

**Inbox** holds every recording, including ones that added shopping items. Search transcripts, open a note to read or copy it, play or share its source audio, and select recordings for deletion. Shopping recordings link to the items they added. Notes without a transcript still have audio. Inbox doesn’t send or schedule anything automatically.

If the watch disconnects, WristSpan retries while Bluetooth is on. **Disconnect** stops retries. After the phone restarts or WristSpan is updated, it reconnects on its own if you left it connected. If Android or you force-stop it, reopen WristSpan to resume.

**Status.** The pulse icon next to the gear turns amber or red when something needs attention, and a banner under the tabs names the most important problem. Tap either to open **Status**, which checks Bluetooth, the COROS app, the watch link, the Groq key, the watch voice button, notifications, battery use and Do Not Disturb access, each with a button to fix it. It also has **Send a test notification to the watch**, **Connection details**, **Copy status for a bug report** (app and Android version, phone model and the check results; no keys, recordings or transcripts) and **Report a problem**, which opens the GitHub bug form with those fields filled in. The checks run on the phone and send nothing.

## Voice takeover

COROS also hears the watch's voice button. When it doesn't understand a command, such as a shopping request, the watch shows "Sorry, try again" and starts listening again. **Voice takeover** stops this. When you start speaking, WristSpan closes the COROS app for that moment, and Android reopens COROS a few seconds later, so the watch stays connected to it.

Voice takeover needs [Shizuku](https://shizuku.rikka.app/), a free app that lets WristSpan close COROS without root. To set it up, open the gear, then **Watch voice button**, and turn on **Answer the voice button**. WristSpan then shows the next step: install Shizuku, start it, and allow WristSpan.

With voice takeover on, WristSpan stops listening when you stop talking: after 1.5 seconds of silence, or 3 seconds once you have talked for more than 6 seconds. You can still press the watch's digital dial to finish sooner, which helps in noisy places. If nobody speaks, it stops after 10 seconds. WristSpan also starts the watch's own **timer**: say "Set a timer for 10 minutes" or "Timer one hour thirty", and the watch shows its timer. Timers can run from 1 second to just under 24 hours.

Alarms and reminders work the same way. "Set an alarm for 7 am" or "Set an alarm for 8.30 tomorrow" sets a one-off alarm for the next time the clock shows that time; the watch shows a short countdown in which you can cancel it. "Set an alarm for 7 every weekday" or "Wake me at 9 on weekends" sets a repeating alarm. The watch only takes a one-off alarm for the next 24 hours, so "Set an alarm for Friday at 7" sets nothing and WristSpan tells you so; say it the day before, or ask for a repeating alarm. "Remind me at 5 pm to call mum", "Remind me tomorrow at 9 about the dentist" or "Remind me in 20 minutes to check the oven" opens the watch's reminder screen, where you confirm or delete it. Times use the phone's clock and time zone. If you leave out the time ("Remind me to call mum"), nothing is set and the watch shows its own hint about saying a time.

WristSpan can also open some watch screens: "Check sleep", "Check the weather", "Check heart rate", "Broadcast heart rate", "Turn on flashlight" and "Start navigation". "Start a run", "Start a trail run", "Open hike", "Start a walk" and "Open strength" open the activity's start screen; you start the activity on the watch. Other screens and activities are not supported yet.

For everything else, such as shopping or a command WristSpan didn't understand, the result appears on the watch's voice screen, for example "Added: milk, eggs", usually within a few seconds. The screen closes by itself about 8 seconds later. If you press the dial to finish, or the text is too long for that screen, the result arrives as a **WristSpan notification on the watch** once the voice screen has closed.

Shopping understands lists and everyday wording: "Add milk, eggs and bread" adds three items, and "We need bananas" or "Get some oat milk" also work.

Shizuku has to be started again after every phone restart. If voice takeover is on but can't work, WristSpan shows a notification; tap it to fix the setup. Until then, recordings still work, but COROS may ask you to try again. Voice takeover is off by default. While an activity is open on the watch, from its start screen until you finish it, WristSpan leaves COROS alone: COROS answers the voice button, as if voice takeover were off. If you switch voice takeover off after using it, the Inbox shows a card that says so, with a button to turn it back on.

## Do Not Disturb sync

To use DND sync on an APEX 4 with Android 15 or later, open the gear, then **Do Not Disturb**, enable **Match the watch's Do Not Disturb**, and tap **Allow Do Not Disturb access**. See [setup and limits](docs/dnd-sync.md).

## Data and privacy

Recording, manual shopping, and DND sync do not require Groq. With a configured key and internet access, WristSpan sends audio to Groq Whisper and sends non-empty transcripts to Groq for action routing. The key stays in the app’s private storage. See [architecture](docs/architecture.md).

## Develop

See [Development](docs/development.md) for SDK setup, Git hooks, Gradle checks, and safe installation. [AGENTS.md](AGENTS.md) points coding agents to the relevant documentation.

## License

WristSpan is free software, released under the [GNU General Public License v3.0 or later](LICENSE) (`GPL-3.0-or-later`). You can use, study, change and share it. If you distribute a modified version, you must publish its source under the same license.

See [third-party notices](THIRD_PARTY_NOTICES.md) for bundled components and their licenses. To contribute, see [Contributing](CONTRIBUTING.md).
