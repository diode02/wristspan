# Verification

Run the [Gradle and hook checks](development.md#setup-and-checks) relevant to the change. Use a disposable recording or test data on a device and do not install or toggle settings on someone else’s device without their authorization. Record the build, Android version, watch model, and what you actually observed. A passing build is not a hardware result.

## What is already automated

The [voice command tests](development.md#voice-command-tests) check how phrases are understood and the exact messages sent to the watch. You don't need to speak every command after a change. On the watch, check one command of each kind the change touches, because only the watch shows what it displays.

## Settings and voice

- Check Recordings, Shopping, Settings, and a dialog in both Android light and dark themes. Run the palette contrast test after changing colors.
- Open Settings from the gear and use both the back arrow and the system Back gesture. Check that controls, section labels, and larger text fit on a small screen.
- Check **Transcription** with no key and with a saved key. A saved key is not proof of a successful Groq call. Do not use or log a real key for automated tests.
- Capture, play, and share a test recording. Make an explicit two-item shopping request; check both items appear once with source audio. Negated, unsupported, and interrupted requests must not add anything.
- Test without internet: the audio remains available and a failed request does not change the list. Deleting a disposable clip removes its transcript and link target, not its associated shopping item.

## Voice Inbox

- Open Inbox, search for a word in a note, then clear the search. Check no results and a recording without a transcript.
- Open a note, play its original audio and copy its transcript. Playback should stop when leaving the page.
- A successful shopping command stays in Inbox and links to its items in Shopping. Verify share, single and bulk deletion using disposable recordings. With a search active, **Select results** must not include recordings outside the search.
- Open **Settings → Watch** to connect and disconnect. On first setup, the optional Inbox prompt should open Settings and be dismissible.
- Open **Status** from the home icon. With everything working, every check is OK and the icon has no tint. Turn Bluetooth off: the icon turns red, the banner names Bluetooth, and **Turn on** opens Android's prompt. **Send a test notification to the watch** arrives within a few seconds.

## Voice takeover

- With **Answer the voice button** off, say something COROS cannot handle, such as a shopping request: the watch should show its "try again" screen, as before.
- Turn it on and follow the Settings steps with Shizuku installed but stopped, then started, then allowed. Each button should appear only for its step, and the status should end at **Ready**.
- With takeover ready, repeat the request: the recording is captured, no "try again" screen appears, and the watch does not start listening again on its own. The diagnostic log should show `VOICE_TAKEOVER stopped COROS result=0`. Check that COROS reconnects to the watch afterwards.
- While speaking with takeover ready, the watch shows **Press the dial to finish** under its own Listening label. Pressing the dial shows a loading symbol and then closes the screen. Speech longer than 30 s ends on its own.
- Say "Add milk… and bread" with a one-second pause and don't touch the dial: listening ends about 1.5 s after the last word, the watch shows **Working…**, then **Added: milk, bread**, and both items are in Shopping. Repeat with background noise; if listening doesn't end, the dial must still work.
- Start listening and say nothing: after 10 s the watch shows **Didn't catch anything**, and the recording is still in the Inbox.
- With takeover on, start an activity and use the voice button on its start screen, while recording and while paused: COROS answers, and the log shows `VOICE_TAKEOVER skipped: activity open` and no `stopped COROS`. Turn phone Bluetooth off and on during the activity and repeat. After finishing, and after discarding, WristSpan answers again.
- Switch **Answer the voice button** off: the Inbox shows the "COROS is answering the voice button" card. **Turn on** switches it back on; **Hide** removes the card until the next time it is switched off.
- Say "Set a timer for 2 minutes", once without touching the dial and once pressing it: the watch shows its own 2-minute timer, and the Inbox entry says **Timer on watch: 2 min**. A timer without a length, or with takeover off, must not send anything from WristSpan.
- Say "Check sleep", "Turn on flashlight" and "Open hike": the watch opens each one, the hike only as far as its start screen, and the Inbox entry says **Opened on watch: …**. "How's the weather?" opens the weather. "Start a bike ride" and "Turn off flashlight" must open nothing.
- Say "Set an alarm for 7 am": the watch shows the alarm for 07:00 with its cancel countdown, and the Inbox says **Alarm sent to watch**. Cancel it on the watch if you don't want it.
- Say "Set an alarm for 7 every weekday": the watch's alarm list shows a repeating 07:00 alarm for Monday to Friday, and the Inbox says **Alarm sent to watch: 07:00 on weekdays**. Delete it afterwards.
- Say "Set an alarm for Friday at 7" (on a day other than Thursday): nothing is set, and the watch then shows a WristSpan notification beginning **Alarm not set**.
- Say "Remind me at 5 pm to call mum": the watch shows its reminder confirm screen with the next 17:00 and "Call mum". Delete it on the watch after the check. "Remind me in 2 minutes" sets a reminder two minutes ahead.
- Say "Remind me to call mum" with no time: nothing is set, the watch shows its reminder hint, and the Inbox says **Reminder needs a time**.
- Say "Add milk, eggs and bread": three separate shopping items are added and the voice screen shows "Added: milk, eggs, bread". Press the dial to finish instead: about 8 s later the same text arrives as a **WristSpan** notification. Say something unsupported: the text says **No supported action found**. With takeover off, nothing on the watch comes from WristSpan.
- Stop Shizuku while connected: the "Voice takeover is paused" notification should appear after about 10 seconds, open Settings when tapped, and clear once Shizuku is started again.
- Restart the phone with WristSpan connected and without opening it: the connection should come back, followed by the paused notification until Shizuku is started. After **Disconnect** and a restart, WristSpan should stay stopped.

## DND and reconnect

- Enable or reconnect with watch DND already on: the Pixel should follow the watch without requiring both devices to return to normal. Reconnect with the watch in Daily and the Pixel independently quiet: neither mode should be changed. Verify the decision in Settings.

- With both devices in normal mode and no watch schedule, toggle watch DND on and off while the phone remains locked. Hold DND across at least two screen-off intervals; verify the app’s rule both activates and clears before unlocking.
- Confirm Pixel quiet changes have no effect on the watch by default. Under **More options**, turn on **Also turn on watch Do Not Disturb from the phone**, toggle Pixel DND, and check the next-minute start, cancellation when quiet mode ends, and preservation of an existing schedule. Verify that manually unmuting the Pixel is respected across reconnects. Do not mistake unrelated Android quiet rules for WristSpan’s rule.
- Step out of Bluetooth range and back, or test a Bluetooth off/on cycle with permission. Check app reconnect and quiet-rule cleanup. Check that **Disconnect** stops retries and that revoking Do Not Disturb access does not crash or initiate new sync.
- Make a new recording with DND sync enabled to check that sharing the connection does not interfere with capture.
