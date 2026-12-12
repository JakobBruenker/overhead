<img src="docs/icon.svg" width="96" alt="Overhead icon" align="right">

# Overhead

Point your phone at the sky and see which aircraft are up there. Overhead puts
live labels over the camera picture: callsign, type, altitude, distance and
speed, all in metric.

![Overhead following a flight](docs/follow.png)

## How it works

* **Position**: GPS gives the phone's latitude, longitude and height.
* **Direction**: the rotation-vector sensor (gyro + accelerometer + compass)
  says where the camera points. Magnetic declination for your location
  corrects magnetic north to true north.
* **Aircraft**: live ADS-B positions from the community networks
  [adsb.lol](https://adsb.lol) (first choice) and [adsb.fi](https://adsb.fi)
  (fallback), polled every 5 s. Neither needs an account or key. Positions are
  dead-reckoned between polls so labels move smoothly.
* **Projection**: each aircraft is converted to East/North/Up relative to you
  (via ECEF, so Earth curvature is included), rotated into the camera frame,
  and projected with the lens's real focal length from Camera2.

Labels are coloured by altitude: coral below 1 500 m, amber below 6 000 m,
teal above. A tick on each marker shows the direction of flight. Aircraft
outside the picture get an arrow at the screen edge.

## Using it

* Tap a label for details (registration, vertical rate, track, line-of-sight
  distance, where to look). Tap again to close.
* **Find** follows one flight anywhere in the world. Type a flight number
  (LH820), an ICAO callsign (DLH820) or a registration (D-AIZB). It stays on
  screen with a pulsing ring, or an arrow at the edge, plus distance and compass
  direction in the status line. Tap Find again to stop following.
* **Range** button cycles 25 / 50 / 100 / 200 km.
* **Align**: phone compasses are often a few degrees off. Tap Align, then drag
  the picture until a label sits on its plane. Tap Done; the offset is saved.
  Reset clears it.
* If the status line says the compass is unsure, wave the phone in a figure 8.

## Build

```
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

No third-party dependencies; Android framework only. Min SDK 26.
