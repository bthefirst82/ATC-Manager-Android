# ATC Manager

Android app to flash and manage Xiaomi LYWSD03MMC thermometers over Bluetooth. It works with the custom firmware from [pvvx/ATC_MiThermometer](https://github.com/pvvx/ATC_MiThermometer).

> **Flashing is at your own risk.** A failed or wrong flash can leave a sensor unusable. This is an unofficial hobby project, not connected to Xiaomi or pvvx.

| Sensors nearby | Flash | History | Tools |
|:---:|:---:|:---:|:---:|
| <img src="screenshots/devices.png" width="200" alt="List of sensors with temperature, humidity, battery and signal"> | <img src="screenshots/flash.png" width="200" alt="Flash tab with custom and stock firmware"> | <img src="screenshots/history.png" width="200" alt="Charts of temperature, humidity and battery"> | <img src="screenshots/tools.png" width="200" alt="Tools for all sensors"> |

| Sensor settings | Set clocks | Calibrate | App settings |
|:---:|:---:|:---:|:---:|
| <img src="screenshots/sensor.png" width="200" alt="Settings of one sensor, such as display and broadcasting"> | <img src="screenshots/clocks.png" width="200" alt="Set the clocks of several sensors at once"> | <img src="screenshots/calibrate.png" width="200" alt="Calibrate sensors with a reference sensor"> | <img src="screenshots/app.png" width="200" alt="Theme, temperature unit, firmware versions and backup"> |

## What it does

- **Devices:** live temperature, humidity, battery and signal of all sensors nearby
- **Flash:** activate a sensor, then install pvvx firmware or go back to stock
- **Settings:** display, broadcasting, measuring, comfort limits, calibration, clock, name, PIN and BindKey
- **History:** charts of the measurements stored in a sensor, and export to CSV
- **Tools for all sensors:** set clocks, compare settings, calibrate with a reference, save all history, update firmware
- **Backup:** names and settings in one file

## Requirements

- Android 8.0 or newer with Bluetooth LE
- A Xiaomi LYWSD03MMC. Other models are not supported.
- More than 40% battery in the sensor for flashing

The app only reads sensors while it is open.

## Install

Download the APK from [Releases](../../releases/latest) and open it on your phone. Android asks once whether you allow installing apps from that source. To update, install the newer APK over the old one.

## Build

You need JDK 17 or newer and the Android SDK. Open the folder in Android Studio, or run:

```
./gradlew assembleDebug
```

The APK is then in `app/build/outputs/apk/debug`. It has another signature than the released APK, so you can't install one over the other. Run the tests with `./gradlew testDebugUnitTest`. Two of them download a small file and are skipped without internet.

## Internet and privacy

- One pvvx version is included. Other versions and all stock firmware are downloaded from the pvvx repository when you need them.
- Sensors with stock firmware 2.1.1_0159 need a key from your Xiaomi account. You sign in on Xiaomi's own page, so the app never sees your password.
- Keys stay on your phone and are not part of backups.

## Credits

- [pvvx/ATC_MiThermometer](https://github.com/pvvx/ATC_MiThermometer): the firmware, and TelinkMiFlasher, which the activation and flashing code is based on
- [Xiaomi-cloud-tokens-extractor](https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor) by Piotr Machowski: the Xiaomi sign-in

Their licenses are in [app/src/main/assets/licenses](app/src/main/assets/licenses).

Made by bthefirst with Claude Code. Licensed under the [MIT License](LICENSE).
