# EggWatch

Shows the QR ticket from the Egged app ("egg", `com.egged.egg`) on a Wear OS watch,
so the exit gate and the ticket inspector can scan your wrist instead of your phone.

> Unofficial personal project. Not affiliated with Egged or HopOn. Use it only to show
> your own valid ticket.

## How it works

- **Phone** — an accessibility service for the Egged app. While Egged is on screen it
  takes a screenshot about once a second; when a QR code appears it copies the code's
  exact module grid (not a re-encoding of its text) and hands it to the watch over the
  Wearable data layer. It presses buttons in Egged only for a ride you start from the
  watch, and it is idle whenever Egged isn't in front.
- **Watch** — keeps the last ticket and shows it full-screen on white at full brightness,
  with how long ago it was captured. A new ticket buzzes the wrist with a notification.
- **Shared** — the phone ↔ watch contract (`/ticket` DataItem) and the module-grid codec.

Nothing leaves your devices: no network access, no accounts.

## What it can and can't do

- ✅ Once the ticket has been copied, the watch shows it with the phone locked in a pocket.
- ✅ Starts a light-rail / Carmelit / cable-car ride from the watch (see below).
- ❌ It can't unlock the phone. If it's locked, the watch asks you to unlock it once.
- ❌ On a bus the phone still has to scan the bus's code.
- ❓ If Egged rotates the code during a ride, the copy on the watch goes stale. The phone
  keeps a ride log so this can be checked on a real ride.

## One-tap tile

> ⚠️ **Tapping the button on the tile buys a ticket and charges your Egged account,
> without asking first.**

Add it on the watch: swipe to the tiles, long-press, **+**, choose **כרטיס בלחיצה**.

If the watch already holds your ticket, the tile **shows it instead of buying**. That works
at the exit gate, even with the phone locked:

| Time since boarding | Tapping the tile |
|---|---|
| Under 3 hours | shows the ticket straight away |
| 3 hours or more, or no ticket | buys |

To buy anyway, tap **כרטיס חדש** above the code (or swipe right), then **לקנות חדש**. If the watch can't
read its saved ticket, it asks.

Otherwise, one tap opens Egged on the phone, finds the station, creates the ticket and shows it on
the watch. If the phone is locked, the watch asks you to unlock it (up to a minute) and
then carries on by itself. If no station is found, it keeps trying for about 90 seconds.
**ביטול** on the watch stops it any time before the ticket is created. Closing the watch
app doesn't: the ticket is still bought, and arrives as a notification.

To avoid paying by mistake:

- If the watch has no copy but Egged shows a light-rail ticket less than 3 hours old, that
  ticket is shown and nothing is bought. An older one (Egged keeps them up for hours) is
  closed first, and a new one is bought. **לקנות חדש** replaces any light-rail ticket that
  is at least 5 minutes old. Israel Railways tickets are shown and never closed.
- If Egged names the same station as your last ticket (within 12 hours), it refreshes the
  station up to twice. Egged sometimes offers the previous station by mistake.
- "Create ticket" is pressed at most once per tap. It is never pressed again automatically.
- It asks first in five cases: Egged shows no ticket but you boarded in the last 3 hours
  (unless you chose **לקנות חדש**), Egged is set to more than one passenger, "create ticket"
  was already pressed in the last 5 minutes, the station is still the same as last time
  after refreshing, or a station left open from an earlier ride couldn't be refreshed.
- Other apps on the watch can't trigger a purchase: the tile carries a secret token.

The button inside the watch app still shows the station and price and asks first.

## Install

Both apps must be signed with the same key (they are when built together, or when both
APKs come from the same release).

### Phone (Android 11+)

1. Install `phone-debug.apk` (or build: `./gradlew :phone:assembleDebug`).
2. Open EggWatch → tap **הפעלה** → turn on **EggWatch – שיקוף כרטיס לשעון** in
   Accessibility settings. If Android says it's a *restricted setting*: Settings → Apps →
   EggWatch → ⋮ → **Allow restricted settings**, then try again.

### Watch (Wear OS 3+)

1. Watch: Settings → System → About → Versions → tap **Build number** 7 times.
2. Settings → Developer options → **ADB debugging** on → **Wireless debugging** on
   (watch on the same Wi-Fi as your computer) → **Pair new device**.
3. Computer:
   ```
   adb pair <ip>:<pairing-port> <code>
   adb install wear-debug.apk
   ```
   After pairing, the watch shows up in `adb devices` on its own (via mDNS).

### Check the link

In the phone app, tap **שליחת QR בדיקה**. A test code should appear on the watch.

## Development

- Toolchain: JDK 21+ (Android Studio's bundled JBR works), Gradle 9.6, AGP 9.4
  (built-in Kotlin), compileSdk 37.
- Build: `./gradlew :phone:assembleDebug :wear:assembleDebug`
- Send a test code without touching the phone (debug builds only):
  `adb shell am broadcast -a com.eggwatch.app.SEND_TEST -p com.eggwatch.app`
- Ride log (screens seen, codes appearing/disappearing, sends):
  `adb shell run-as com.eggwatch.app cat files/ride-log.jsonl`
