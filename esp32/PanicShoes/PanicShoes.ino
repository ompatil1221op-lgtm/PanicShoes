/*
  Panic Shoes - ESP32 firmware
  - Reed switch on GPIO 4 (other leg to GND)  -> trigger when magnet passes
  - NEO-6M GPS on UART2: GPS TX -> GPIO 16, GPS RX -> GPIO 17
  - BLE server "PanicShoes" notifies the phone:
        "G,lat,lon,fix"  every 5 s   (GPS update)
        "T,lat,lon,fix"  on trigger  (panic)
  Library needed: TinyGPSPlus (Mikal Hart) - install from Library Manager.
  Board: "ESP32 Dev Module" (ESP32 Arduino core 2.x or 3.x)
*/
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <TinyGPSPlus.h>

#define SERVICE_UUID "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define CHAR_UUID    "beb5483e-36e1-4688-b7f5-ea07361b26a8"

const int REED_PIN   = 4;
const int GPS_RX_PIN = 16;   // ESP32 RX2  <- GPS TX
const int GPS_TX_PIN = 17;   // ESP32 TX2  -> GPS RX
const unsigned long GPS_BAUD = 9600;
const unsigned long COOLDOWN_MS = 10000;   // ignore new triggers for 10 s
const unsigned long GPS_PERIOD_MS = 5000;

TinyGPSPlus gps;
HardwareSerial gpsSerial(2);
BLECharacteristic *chr;
bool deviceConnected = false;

int lastReed = HIGH;
unsigned long lastChange = 0;
unsigned long lastTrigger = 0;
bool everTriggered = false;
unsigned long lastGpsSend = 0;

class ServerCb : public BLEServerCallbacks {
  void onConnect(BLEServer *s) override { deviceConnected = true; Serial.println("Phone connected"); }
  void onDisconnect(BLEServer *s) override {
    deviceConnected = false;
    Serial.println("Phone disconnected");
    BLEDevice::startAdvertising();
  }
};

void sendLocation(char type) {
  bool fix = gps.location.isValid() && gps.location.age() < 10000;
  double lat = fix ? gps.location.lat() : 0.0;
  double lon = fix ? gps.location.lng() : 0.0;
  char buf[48];
  int n = snprintf(buf, sizeof(buf), "%c,%.6f,%.6f,%d", type, lat, lon, fix ? 1 : 0);
  Serial.println(buf);
  if (deviceConnected) {
    chr->setValue((uint8_t *)buf, n);
    chr->notify();
  }
}

void setup() {
  Serial.begin(115200);
  pinMode(REED_PIN, INPUT_PULLUP);
  gpsSerial.begin(GPS_BAUD, SERIAL_8N1, GPS_RX_PIN, GPS_TX_PIN);

  BLEDevice::init("PanicShoes");
  BLEDevice::setMTU(185);
  BLEServer *server = BLEDevice::createServer();
  server->setCallbacks(new ServerCb());
  BLEService *service = server->createService(SERVICE_UUID);
  chr = service->createCharacteristic(CHAR_UUID, BLECharacteristic::PROPERTY_NOTIFY | BLECharacteristic::PROPERTY_READ);
  chr->addDescriptor(new BLE2902());
  service->start();

  BLEAdvertising *adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SERVICE_UUID);
  adv->setScanResponse(true);
  BLEDevice::startAdvertising();
  Serial.println("Panic Shoes ready");
}

void loop() {
  while (gpsSerial.available()) gps.encode(gpsSerial.read());

  // Reed switch (closed = LOW) with 50 ms debounce
  int r = digitalRead(REED_PIN);
  if (r != lastReed && millis() - lastChange > 50) {
    lastChange = millis();
    lastReed = r;
    if (r == LOW && (!everTriggered || millis() - lastTrigger > COOLDOWN_MS)) {
      everTriggered = true;
      lastTrigger = millis();
      Serial.println("TRIGGER!");
      sendLocation('T');
      delay(300);
      sendLocation('T');   // repeat once in case a notification is lost
    }
  }

  if (millis() - lastGpsSend > GPS_PERIOD_MS) {
    lastGpsSend = millis();
    sendLocation('G');
  }
}
