# Secure Login: Device-Conditioned Authentication (Android)

The app has a simple login screen, but a correct password is not enough to get in. Login is approved only when the device itself is in a specific real-time state, read from Android sensors and system services, and meets the five defined conditions at the moment the **Login** button is pressed.

## How it works

The login screen has one password field and one **Login** button. On each press, the app checks all five conditions below. Login succeeds only if every one of them holds at that moment (logical AND). Any failure shows an error that lists which conditions failed.

## The five conditions

1. **Ambient light** – The ambient light level is 100 lux or higher. Read via `SensorManager` with `Sensor.TYPE_LIGHT`.
2. **Screen brightness** – Screen brightness is at the maximum value (255), whether it was set manually or reached through adaptive brightness. Read via `Settings.System.SCREEN_BRIGHTNESS`.
3. **Step counter** – The user has taken at least 10 steps since the login screen was opened. Read via `SensorManager` with `Sensor.TYPE_STEP_COUNTER`.
4. **Ringer mode** – The ringer is set to sound (Normal), not silent or vibrate. Read via `AudioManager.getRingerMode()`.
5. **Time-based password** – The entered password equals the current time in `HH:mm` format (24-hour, e.g. `17:25`).

## Implementation details

**Step counter baseline.** `TYPE_STEP_COUNTER` reports the total steps since the device last rebooted, not since the app was opened. The app therefore stores the first reading as a baseline (`startSteps`) and counts `current - startSteps`. The baseline resets every time the screen is entered (`onResume`), so only steps taken while on the login screen are counted.

**Minute rollover grace.** The password must match the current time in `HH:mm` format. The previous minute is also accepted, but only during the first 5 seconds of the new minute. This covers a user who typed the correct time and pressed Login exactly as the minute changed. A user who typed the time and then waited is rejected.

## Permissions

- **`ACTIVITY_RECOGNITION`** – Required for the step counter on Android 10 and above. It is a runtime permission, so the app requests it from the user.

The other four conditions require no permissions. The app requests `ACTIVITY_RECOGNITION` once on launch and again on each Login press for as long as it has not been granted.

## Demo / debug panel

Below the Login button, a live readings panel shows the current light level, screen brightness, step count and ringer mode, so each condition can be checked during a demo.

## Testing checklist

- The room is bright enough for the live panel to show 100 lux or more
- The screen brightness slider is at maximum and the panel shows 255/255
- Walk at least 10 steps after opening the screen
- The ringer is set to sound (not silent or vibrate)
- Type the current time in `HH:mm` format (e.g. `17:25`) and press Login