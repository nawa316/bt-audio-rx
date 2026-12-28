# BT Audio Rx

Turn a rooted Android tablet (tested on Samsung Galaxy Tab A 8.0 `SM-P355`, Android 7.1.1 with Magisk) into a **Bluetooth Audio Receiver (A2DP Sink)** with an ON/OFF toggle and real-time FFT Equalizer.

## Features
- **One-Tap ON/OFF Switch:** Dynamically starts/stops Android's native `com.android.bluetooth/.a2dpsink.A2dpSinkService` via root (no reboot or system APK patching required).
- **Real-Time FFT Equalizer Preview:** Live 22-bar spectrum visualizer capturing the real audio output mix (`Visualizer(0)`).
- **DockHome Companion Sync:** Exports live A2DP Sink connection/playback state to `/data/local/tmp/btaudiorx_state.json` so [DockHome](https://github.com/nawa316/dockhome) displays cover art, media controls, and real-time FFT equalizer bars together.
- **Auto-Enable on Boot** & quick 300s Bluetooth Discoverable button for pairing.

## Build
```bash
# Set Android SDK path in local.properties: sdk.dir=/path/to/Android/Sdk
gradle :app:assembleDebug
```
