# WAndReply

Rule-based auto-reply for Android messengers. Replies through the notification's
own quick-reply box, so it uses the official app — no unofficial WhatsApp client,
no linked-device session to lose, no QR to rescan.

**Status: v0.1, not yet verified on a device.** The rule engine is covered by unit
tests; the notification plumbing has not been exercised against a real phone yet.

## Why another one

Every open-source Android auto-reply app I could find replies to *everything*. The
switch is global: all chats or none, all groups or none. That makes them unusable
for anything but an away message.

WAndReply inverts the default: **no rule matches, nothing is sent.** Silence is the
normal outcome, not a failure.

## What you can filter on

| Field | Source | Notes |
|---|---|---|
| `app` | notification package | `com.whatsapp`, `com.whatsapp.w4b`, Telegram, Signal… |
| `chat` | `MessagingStyle.conversationTitle` | group name, or contact name for 1:1 |
| `shortcut` | `Notification.shortcutId` | group JID or contact LID; survives renames |
| `sender` | `Person.name` of the last message | who spoke inside the group |
| `senderUri` | `Person.uri` / `Person.key` | may carry `tel:` — **unverified**, see below |
| `text` | last message body | |
| `onlyGroups` | `EXTRA_IS_GROUP_CONVERSATION` | official flag, not a guess |
| `schedule` | device clock | time window (may cross midnight) + weekdays |

Each text field matches with one of `contains`, `equals`, `starts`, `ends`, `regex`
(case-insensitive by default). A malformed regex never matches — it does not crash
the service and it does not fall through to "reply anyway".

Behaviour controls: `action` (`reply` or `ignore`), `delayMinSeconds` /
`delayMaxSeconds` (random within the range), `cooldownSeconds` (per rule, per chat).

The strongest field is `shortcut`. On WhatsApp it is the group's JID for a group
chat and the contact's LID for a 1:1 chat, and unlike a display name it does not
change when the group or contact is renamed. The log prints it for every
notification so it can be read off and pasted into a rule.

Rules are evaluated in order; the first match wins. An `ignore` rule placed above
the others is the readable way to carve out an exception.

## Example

```json
{
  "rules": [
    {
      "id": "never-this-group",
      "chat": { "mode": "contains", "value": "Noisy Group" },
      "action": "ignore"
    },
    {
      "id": "morning-greeting",
      "app": "com.whatsapp",
      "chat":   { "mode": "equals",   "value": "Team Morning" },
      "sender": { "mode": "equals",   "value": "Budi" },
      "text":   { "mode": "contains", "value": "semangat pagi" },
      "onlyGroups": true,
      "schedule": { "from": "05:00", "to": "10:00", "days": [1,2,3,4,5] },
      "reply": "Selamat pagi 🙏🏻",
      "delayMinSeconds": 60,
      "delayMaxSeconds": 900,
      "cooldownSeconds": 3600
    }
  ]
}
```

A rule with no matching condition at all is **rejected on save** — that is the one
mistake that turns this into a spam bot.

## Matching by phone number

Android notifications carry a *display name*, not a number. Three cases:

1. **Sender not in your contacts** — WhatsApp shows the phone number as the name,
   so matching `sender` against the number works directly.
2. **Sender saved** — you see the contact name. Save the contact with the number in
   its name and match with `contains`.
3. **`Person.uri`** — if the messenger populates it with `tel:+…`, matching on the
   real number works. Whether WhatsApp does this is **not yet confirmed**; the app
   prints `uri=` in its log screen so you can check on your own device.

## Observe before you arm

Replying and watching are separate switches. With **Replies enabled** off the
service still reads every notification and records what it would have decided, so
a phone can sit and watch for days before a single rule is armed. That is the
intended way to discover the exact chat names, sender names and ids a messenger
produces on *your* device.

**Capture log to file** additionally appends the log to the app's private storage
(`files/capture.log`, rolled once at 2 MB). Without it the log is the last 200
lines in memory and is lost whenever the process restarts — no use for a capture
that runs overnight.

Read it back over adb:

```
adb shell run-as io.github.ivosetyadi.wandreply cat files/capture.log
```

## Install

1. Build: `./gradlew :app:assembleDebug`
2. Install the APK, open the app, grant **notification access**
3. Paste your rules, press **Simpan** (validation runs first), flip **Bot aktif**
4. Watch the log screen — every notification seen is listed with its decision
   (`lewat` = no rule matched, `abaikan` = an ignore rule matched, `BALAS` = replied)

Known constraints, all inherent to the approach:

- The chat must **not be muted** — muted chat means no notification means no reply.
- The notification must still exist when the reply is sent. Opening that chat on the
  phone dismisses it; delayed replies are therefore the most fragile part.
- Notification access is granted **per app, for all notifications**. The code only
  looks at packages named in your rules, but the OS grant is broad. Do not install
  this on a phone that receives banking OTPs.
- Automated replies remain against WhatsApp's Terms of Service. Using the official
  app lowers the detection surface; it does not make it permitted.

## Privacy

The app declares **no `INTERNET` permission**. It cannot send anything off the
device, and that is enforced by the OS rather than by the code being careful.

By default the log is in memory only — the last 200 lines, gone when the process
ends. Rules live in `SharedPreferences`.

**Capture mode is the exception**: while it is on, log lines including message
text are appended to the app's private storage. Other apps cannot read it, but it
does survive reboots. It is off by default; turn it off again once the rules are
tuned, and press **Clear** to delete the file.

## Licence

MIT. See [LICENSE](LICENSE).
