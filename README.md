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
device. Message content is never written to disk — the log is in memory only and
disappears when the process ends. Rules live in `SharedPreferences`.

## Licence

MIT. See [LICENSE](LICENSE).
