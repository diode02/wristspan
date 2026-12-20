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
| Intent result | 2 = session, 3 = `2`, 4 = intent ID, 5 = intent payload | Watch runs the action. Seen: intent `13` = timer, payload `07 0a05 08<id> 10<seconds> 00` (`10 78` = 120 s) |
| Tip | 2 = session, optional 4 = tip kind, 5 = `"sid_notice_voice_intenttip,<tip id>"` | Watch shows a tip. Seen: `va_no_intent_tip` (the **"try again"** screen; kind absent or `4`) and `va_open_daily_tip` (kind `6`) |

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
