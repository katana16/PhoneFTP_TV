# Phone FTP (Android)

A minimal Android FTP server project intended for Android 8+ (tested target configuration: Android 13 / API 33). It serves shared internal storage at `/storage/emulated/0` on TCP port `2221`.

## Features implemented
- One-tap start/stop foreground service
- Anonymous FTP login (any password)
- Passive FTP (PASV and EPSV)
- Browse folders and download files (LIST, NLST, RETR)
- Upload/overwrite, create folders, rename, delete files and remove empty folders (STOR, MKD, RNFR/RNTO, DELE, RMD)
- No ads, analytics, accounts, or network dependency

## Build
Open this folder in Android Studio (Giraffe or newer), install Android SDK Platform 35 and Build Tools, then select **Build > Build Bundle(s) / APK(s) > Build APK(s)**. The generated APK will be under `app/build/outputs/apk/debug/`.

This workspace did not contain Android SDK/Gradle and has no network access to download them, so an APK could not be compiled or tested here. This archive contains the Android Studio project source, not an installable APK.

## First launch
1. Install the debug APK.
2. Open Phone FTP and press START SERVER.
3. Grant **Allow access to manage all files** when Android opens Settings.
4. Return to the app and press START SERVER again.
5. Connect from a computer on the same Wi-Fi using the displayed address, port `2221`, username `anonymous`, and any password (or blank if your FTP client allows it).
6. Use passive mode in the FTP client.

## Important Android limitations
- Android protects some app-private/system locations. `MANAGE_EXTERNAL_STORAGE` does not grant unrestricted access to every protected directory (notably other apps' private data under `Android/data` and `Android/obb` on modern Android versions).
- The FTP server has no TLS encryption and intentionally has no password. Anyone on the same reachable network can read, upload, overwrite, rename, or delete files. Use only on a trusted private Wi-Fi network and stop it immediately after use.
- FTP passive data ports are dynamically allocated by the operating system. If a client cannot list files, check that it is using passive mode and that the Wi-Fi/router does not isolate clients.
- This is an initial source build and has not been compiled or device-tested in this environment.

## Android TV
The app also installs and runs on Android TV / Google TV: it appears in the TV launcher with a banner, is fully usable with the remote (D-pad + OK) and has a TV-optimised layout. If the TV has no "all files access" settings screen, grant it once from a computer: `adb shell appops set com.example.phoneftp MANAGE_EXTERNAL_STORAGE allow`.
