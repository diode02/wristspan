# COROS watch protocol notes

Observed on a COROS APEX 4 (firmware V3.2208) with COROS app 4.12.8 on Android, from Bluetooth HCI snoop logs. These notes cover traffic we saw, not a complete specification. The COROS APK is packed, so its source is not used here. Examples below are synthetic. Keep raw captures out of Git: they include notification text and device identifiers. Store them in the ignored `local/coros-re/captures/` folder.

## GATT map

Android `getInstanceId()` reports the value handle. Match characteristics by UUID, not by handle.

| Handle | Characteristic | Props | Use |
| --- | --- | --- | --- |
| 0x1c / 0x19 | `6e400002/3-b5a3-f393-e0a9-77656c6f6f70` | write-no-rsp / notify | Command channel: settings, DND, sync control (see below) |
| 0x22 / 0x1f | `6e400002/3-b5a3-f393-e0a9-e50e24dcca9e` | write-no-rsp / notify | Bulk data in chunks (`78`, `7c` frames: activity and file transfer) |
| 0x28 / 0x25 | `6e400002/3-b5a3-f393-e0a9-77757c7f7f70` | write-no-rsp / notify | Phone notifications pushed to the watch (`79 00 ff …`, package, app name, text) |
| 0x43 | `b5114592-b4f0-4c72-b3b4-5de55e04c856` | notify | Voice: watch → phone audio and session state (`c2`) |
| 0x48 | `0997735b-b167-4a0b-bfb3-b971a4113ea9` | notify | Voice: watch acks for phone replies (`c3`) |
| 0x4b | `92a5f7a4-5e4b-4133-a06c-8010132eb798` | write-no-rsp | Voice: phone → watch transcript, end and result (`c3`) |
| 0x46 | `3deb5ddb-c7e6-427d-95ee-118320bb385d` | write-no-rsp | Not seen in use |

All three voice characteristics sit in service `dc522617-9a51-4bbf-b0e0-d3c538b30c60`.

## Frame envelope

`type 00 01 len <protobuf payload> checksum`. The checksum is the sum of every byte after the type byte and before the checksum, mod 256 (the same rule as the DND `a7` frame). One voice result used `c3 00 02 len 00 <payload> checksum`. The meaning of the `02` and the extra `00` is unknown.

## Activity status

While an activity is open, the watch sends `0d 00 06 <len> <protobuf> <checksum>` on handle 0x19 about once a second (longest silence seen on a live link: 27 s). Field 1 is a time. Field 2, when present, is a status block; its field 1 differs by activity type and its field 3 is the state. Frames without field 2 carry live data only, including location and heart rate, so treat raw captures as private.

| State | Seen when |
| --- | --- |
| `1` | Activity start screen |
| `2` | Recording |
| `3` | Paused |
| `4` | Finished |
| `5` | Paused activity went silent for 9 minutes, then resumed (probably "resume later") |
| absent (`0`) | Discarded or left |

After a Bluetooth reconnect the watch sends its state again. One live-data frame can follow the end of an activity. Pressing the voice button on a start screen sends state `0` and then `1` about 1 ms apart, some 150 ms before the voice session starts, so WristSpan waits 2 s before it treats an activity as ended.

## Voice session

### Watch → phone (`c2`, handle 0x43)

| Field | Meaning |
| --- | --- |
| 2 | Session ID (random varint, constant for one session) |
| 3 | State: `1` start, `3` audio, `2` recording stopped, `4` cancelled or closed |
| 5–9 | 16000 Hz, 2 ch, 16 bit, sequence, 28-byte frames (parsed by `VoicePacket`) |
| 10 | Audio |

### Phone → watch (`c3`, handle 0x4b)

| Message | Fields | Effect seen |
| --- | --- | --- |
| Partial transcript | 2 = session, 3 = `3`, 5 = text | Live text on the watch, sent many times while you speak |
| Recognition done | 2 = session, 3 = `4` | Sent right after the final transcript |
| Intent result | 2 = session, 3 = `2`, 4 = intent ID, 5 = slot block (below) | Watch runs its own action and shows its own screen |
| Tip | 2 = session, optional 4 = intent ID, 5 = `"<title id>,<body id>"` | Watch shows a preset screen. Seen: `sid_notice_voice_intenttip,va_no_intent_tip` (the **"try again"** screen) and `…,va_open_daily_tip` (intent `6`) |

Tips name strings stored on the watch; they are not free text. An unknown ID shows a generic "what you can say" help screen, and the watch then starts listening again, just as after "try again". WristSpan sends only two tips, both preset by the watch for "say a time": `vc_set_alarm_tip,vc_set_alarmtime_tip` (intent 1) and `vc_set_reminder_tip,va_daily_note_tip` (intent 255), when an alarm or reminder has no usable time.

### Intent results

An intent result uses a longer header: `c3 00 02 <len> 00 <protobuf> <checksum>`, where `len` counts the protobuf after the extra `00`. Field 5 holds a slot block:

```
<length of slot list> <slot list: repeated field 1 {1: slot ID, 2: value}> <length of text> <text>
```

A text slot's value is the byte length of its text, which follows the slot list. With no text, the block ends in `00`. A synthetic timer result for 120 s, as WristSpan sends it:

```
c3 00 02 12 00  10 ac02  18 02  20 0d  2a 09  07 0a05 088f02 1078 00  83
                session  result intent 13     slot 271 (timer_duration) = 120
```

| Intent | ID | Slots seen |
| --- | --- | --- |
| Timer | 13 | 271 `timer_duration` in seconds |
| Alarm | 1 | 1 `time`, 259 `week_repeat`: a day mask, Monday = bit 0 … Sunday = bit 6, with no value for a one-off alarm |
| Reminder | 255 | 1 `time`, 2 `note` (text) |
| Open screen or tool | 6 | 257 `daily_type`, 274 `sys_setting_value`: -1 (a ten-byte varint) opens a screen, 1 switches a tool on |
| Open activity | 5 | 256 `sport_cmd`, 274 = 1. Opens the start screen only |
| Media control | 9 | 9 = 1 pause, 9 = 3 next track. Controls the watch's own player, not the phone; WristSpan does not send it |

Codes seen in slot 257: 261 heart rate, 262 sleep, 270 weather, 522 heart rate broadcast, 525 navigation, 538 find my phone, 548 flashlight (with 274 = 1). In slot 256: 0 run (sent with no value), 2 trail run, 4 hike, 5 walk, 23 strength. For find my phone, the watch then sends `04 00 00 00` on handle 0x19 and expects the phone app to ring, so WristSpan does not send that code.

Times are seconds since 2014-01-01 00:00 UTC. For alarms and reminders the watch shows a confirmation screen. WristSpan implements these three and the two open intents; its encoders reproduce the captured COROS frames byte for byte (see `CorosVoiceWireTest`). A reminder note is sent as text after the slot list, with slot 2 holding its byte length; with no note only slot 1 is sent.

For alarms, COROS sends the next ring time in slot 1. A repeating alarm carries its days in slot 259: "every weekday" was `0x1f`, "every Saturday" `0x20` and "every Saturday and Sunday" `0x60`, each with the next matching day as its time. A one-off alarm on a later day ("Set an alarm for Friday at 7") is sent the same way, with that day's time and no repeat value, but the watch then sets a reminder instead of an alarm: a one-off watch alarm can only be for the next time the clock shows it. WristSpan therefore sends no alarm for such a request.

The watch replies to each write on handle 0x48 with a short ack: `c3 00 01 01 02` for text and end, and `c3 00 01 02 03` after an intent result.

### Timing

COROS runs speech recognition on the phone and decides when you have stopped talking. The watch stops recording only **after** COROS sends "recognition done" plus a result or tip, and it reports state `2` within about 10 ms. In the sample below the session lasted about 6 seconds:

```
t+0.0  W→P c2 state=1, then state=3 audio …
t+2.4  P→W c3 state=3 " Set a time"            (partials keep coming)
t+5.9  P→W c3 state=3 "Set a timer for 2 minutes."
t+5.9  P→W c3 state=4                          (done)
t+6.0  P→W c3 00 02 … state=2 intent=13 120 s  (timer)
t+6.0  W→P c2 state=2                          (recording stops)
t+11   W→P c2 state=4                          (result screen closed)
```

For speech COROS cannot classify, such as a shopping item, it sends `va_no_intent_tip`, which is the "try again" screen. If you cancel on the watch, the watch sends state `4` and then `2`, and the phone sends nothing.

### Without COROS

These apply when voice takeover has stopped COROS for the session:

- The watch closes a session after about 8 s without any phone reply (state `4`, then `2`). Replies sent after that are acknowledged but not shown. **An ack does not mean the watch displayed anything.**
- Sending partial text about once a second while audio arrives keeps the session open. The text appears under the watch's own "Listening" label.
- Without `done`, text sent after the user stops talking is still shown, for example a result. The watch closes the screen about 8 s after the last text (state `4`, then `2`).
- Sending `done` while the watch is recording stops it within about 0.2 s (state `2`) and opens the loading screen. A second `done` starts its 7 s again.
- Pressing the digital dial ends recording: the watch sends state `2`, shows a loading symbol and waits. Text sent after that is not shown. After `done` the loading screen stays for about 7 s and then closes (state `4`); an intent result or tip replaces it at once with the watch's own screen. The back button closes it at once too, but cancels the session. No-slot intent results for intents 0 or 9, and phone states 2, 5 or 6, did not close it sooner. The preset tip `sid_notice_command_not_supported,va_open_sport_tip` (intent 5) closes it in 1–2 s with "Command not supported".
- Android restarts COROS within seconds, and about 10 s into a long session it rejoins and answers "try again". WristSpan stops COROS again every 6 s while audio is still arriving.

## Phone notifications (handle 0x28)

COROS forwards phone notifications by writing one frame per notification on `6e400002…7f7f70` (write without response; the watch does not acknowledge them):

```
79 <packets left> ff | 00 <len> package | 10 <len> app name | 20 <len> "title:text" | 30 01 <flag> | 00
```

Fields are a tag byte, a length byte and the bytes. Long notifications span several packets of up to 240 bytes: the second byte counts down to `00`, and continuation packets use `7f` in place of `ff`. The flag is `00` for ordinary messages; `06` and `11` (calls) were also seen. Any package name is accepted, including one COROS was never told about.

**The watch drops notifications while its voice screen is open**, including the loading screen after `done`. WristSpan therefore waits for the watch to report state `4` before sending one.

## Why WristSpan stops COROS instead of answering

Tested 2026-12-20 on APEX 4 firmware V3.2208:

- **Answering after COROS fails.** The watch acknowledges a second "done" plus tip from another app but keeps COROS's `va_no_intent_tip`.
- **Answering before COROS fails.** A "done" sent before COROS stops recording right away, but COROS still finishes recognition about 1.3 s later. The watch then shows its "try again" tip, which replaces ours.
- **The tip causes the automatic retry.** About 6 seconds after `va_no_intent_tip`, the watch opens a new voice session by itself.
- **Without COROS the watch behaves.** It listens until you press finish or for about 8 seconds (reported as state `4`), then closes, with no tip and no retry.
- **Force-stopping COROS when a session starts works.** Android restarts the process within 1–2 s through its notification listener. COROS re-subscribes and repeats its handshake (`a5`) about 8 s later. It sent no voice replies for any of the four test sessions it missed.
- **Pausing COROS (`pm suspend`) does not stop it.** Its notification listener keeps it running.

## Command channel (`6e400002…6f6f70`)

The first byte is the command; the watch replies with the same first byte on 0x19. Families seen: `08`, `09`, `0c`, `0d` (frequent status), `78`, `7c`, `7d`, `8b`, `8c`, `90`, `a5`, `a6`, `a7` (DND query), `86` (DND schedule), `a8`, `aa`, `af`, `b0`, `b2`, `ba`, `bd`, `be`, `c0`, `c8`, `ca`, `cb`. Only `a7` and `86` are decoded, in `CorosDndWire`.

## Reproducing a capture

1. Developer options → **Enable Bluetooth HCI snoop log** → Enabled, then turn Bluetooth off and on.
2. Run the test on the watch and note the time.
3. Run `adb bugreport`. The log is at `FS/data/misc/bluetooth/logs/btsnoop_hci.log` in the zip.
4. Decode ATT traffic with a btsnoop parser, or with Wireshark filtered on `btatt`.
