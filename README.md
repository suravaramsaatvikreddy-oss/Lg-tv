# LG TV Remote (Kotlin, Jetpack Compose)

WiFi remote for LG webOS TVs. Works over your local network (no cloud).

## Features
D-pad / OK / Back / Home / Exit / Menu / Info, number pad, colour keys, volume + slider + mute
(phone volume buttons also control the TV), channel up/down, media keys, touchpad pointer + scroll,
installed-app launcher, input switcher, text keyboard, on-screen TV messages, 3D on/off,
power off, power on via Wake-on-LAN, TV auto-discovery (SSDP) and remembered pairing.

## Build the APK with GitHub (no Android Studio needed)
1. Create a new GitHub repo and upload ALL files of this folder (keep the `.github` folder!).
2. Open the **Actions** tab -> **Build APK** -> wait for the green tick (about 5 min).
   (If it did not start: Actions -> Build APK -> **Run workflow**.)
3. Open the finished run -> **Artifacts** -> download **LG-TV-Remote-APK**, unzip, copy `app-debug.apk` to the phone and install
   (allow "Install unknown apps").

## First use
1. Phone and TV on the same WiFi.
2. Open the app -> **Scan for TV** (or type the TV IP) -> **Connect**.
3. Press **Allow / Yes** on the TV pairing popup. The key is saved; next time it connects automatically.
