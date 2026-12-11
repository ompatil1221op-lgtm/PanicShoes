# Panic Shoes

Shoe circuit (ESP32 + reed switch + NEO-6M GPS)  --BLE-->  Android app  -->  auto call + one SMS with Google Maps location.

## 1. Wiring (ESP32 DevKit, 30-pin)
| Part | Wire | ESP32 |
|---|---|---|
| Reed switch | one leg | GPIO 4 |
| Reed switch | other leg | GND |
| NEO-6M | VCC | 3V3 |
| NEO-6M | GND | GND |
| NEO-6M | TX | GPIO 16 (RX2) |
| NEO-6M | RX | GPIO 17 (TX2) |

Magnet goes in one shoe, the reed switch in the other. When the magnet passes the switch it closes, which triggers the alert.
Power: a small 5 V power bank into the USB port, or a LiPo with a TP4056 charger + 5 V boost into VIN.
The NEO-6M needs a clear sky. The first GPS fix can take a few minutes; keep it outdoors the first time.

## 2. Flash the ESP32
1. Arduino IDE -> install "esp32 by Espressif" in Boards Manager.
2. Library Manager -> install "TinyGPSPlus" (Mikal Hart).
3. Open esp32/PanicShoes/PanicShoes.ino, board "ESP32 Dev Module", upload.
4. Serial Monitor (115200) shows GPS lines like `G,18.520430,73.856744,1` and `TRIGGER!`.
   `fix = 0` means the GPS has no fix yet (the app then uses the phone's GPS).

## 3. Build the APK
1. Install Android Studio (latest). File -> Open -> select the PanicShoes folder.
2. Let Gradle sync (needs internet the first time). If it offers to upgrade the Android Gradle Plugin, accept.
3. Build -> Build Bundle(s)/APK(s) -> Build APK(s). Click "locate" in the popup.
   File: app/build/outputs/apk/debug/app-debug.apk
4. Copy the APK to the phone and install it (allow "install unknown apps").

## 4. First run on the phone
1. Open the app, tap "Grant permissions" -> Allow everything (Nearby devices, Location, SMS, Phone, Notifications).
2. Tap "Allow background running" -> Allow.
3. Keep Bluetooth and Location ON.
4. Type the emergency number (with country code, e.g. +91...) -> Save number.
5. Power the shoe. Status should change to "Connected to shoe".

## 5. How it behaves
- Trigger -> 5 s countdown (app screen + notification with CANCEL) -> call the saved number (no speaker) -> one SMS with a Google Maps link.
- Location: shoe GPS if it has a fix, otherwise the phone's GPS.
- Saving a new number replaces the old one.
- The shoe must be connected via BLE when triggered. If the phone is out of range, nothing can be sent.

## Option B: get the APK without installing Android Studio (GitHub Actions)
1. Create a free GitHub account and a new empty repository.
2. Upload ALL files of this folder to it (drag and drop in the browser; make sure the hidden `.github` folder is included).
3. Open the repository's "Actions" tab -> "Build APK" -> wait about 5 minutes for the green tick.
4. Open the finished run -> Artifacts -> download "PanicShoes-APK" (a zip containing app-debug.apk).
5. Send app-debug.apk to the phone and install it.
