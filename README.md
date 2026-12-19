# NetGate

A private, no-server Android firewall + debloater.

| Tab | What it does |
|---|---|
| **Firewall** | Switch an app ON to cut its internet. Optional: only on mobile data, only between set times (e.g. 08:00-17:00). Uses a local VPN that never leaves the phone. |
| **Debloat** | Disable, remove (for your user only) or restore system apps using shell permission. A protected list stops you removing things the phone needs. |
| **ADB** | Pairs with the phone's own Wireless debugging so the app can run shell commands. Includes a small terminal. |

No server, no account, no data collection. Everything runs on the phone.

## Build the APK on GitHub (no PC needed)

1. Put this whole folder in a GitHub repo (see "Getting the code to GitHub" below).
2. Push to the `main` branch. The workflow in `.github/workflows/build.yml` starts by itself.
3. Open the repo, then **Actions**, then the latest run. When it turns green:
   - **Releases** (right side of the repo page) has `NetGate build N` with the APK file. Open it on your phone and download it, or
   - the run page has an `NetGate-apk` artifact (a zip containing the APK).
4. Install the APK (allow "install unknown apps" for your browser when asked).

Every build is signed with the same key (`debug.keystore` in this repo), so a new build installs as an update over the old one and keeps your ADB pairing. If you ever publish the app, replace it with your own private release key.

## Getting the code to GitHub from a phone

Browsers on phones can't upload folders, so the easiest way is **Termux**:

```bash
pkg install git unzip
unzip NetGate.zip && cd NetGate
git init -b main
git add -A
git commit -m "first version"
git remote add origin https://github.com/YOUR_USER/NetGate.git
git push -u origin main      # password = a GitHub personal access token
```

(Alternatives: GitHub Codespaces or github.dev, where you can drag the folder in.)

## First run

1. Open NetGate, go to **Firewall**, switch an app ON, and allow the VPN request.
2. For debloating or shell commands, go to **ADB**:
   - Developer options, then **Wireless debugging** ON (needs Wi-Fi).
   - Tap **Start pairing helper**, then in Wireless debugging tap **Pair device with pairing code**. Pull down the notification and type `PORT CODE` (for example `37123 456789`).
   - Tap **Connect**.
3. Wireless debugging turns off after a reboot, so repeat the Connect step when you want to debloat again. The firewall itself does not need ADB.

## Good to know

- **One VPN at a time.** While the firewall is ON, other VPN apps (v2rayNG etc.) can't run. The experimental "ADB shell" mode tries to avoid this, but the command only exists on some Android versions. Check the log on the ADB tab to see if your phone accepts it.
- **Debloat is reversible.** "Remove" only hides the app for your user (`pm uninstall -k --user 0`), so it frees no storage. **Restore** brings it back, and a factory reset restores everything.
- **Disable before Remove.** Try Disable first and use the phone for a day.
- **Battery savers** on Tecno, Infinix, Xiaomi and similar phones may kill the app and the schedule alarm. Set NetGate to "No restrictions" in battery settings.

## If the build fails

The most likely trouble spot is `AdbManager.kt`, the only file that talks to the `libadb-android` library. Open the failed run, copy the red error lines and send them to me.

## Project layout

```
app/src/main/java/app/netgate/
  MainActivity.kt      entry point
  Ui.kt                the three tabs (Jetpack Compose)
  Engine.kt            decides what is blocked now, schedule alarm, shell blocking
  BlockVpnService.kt   the local black-hole VPN
  AdbManager.kt        ADB pairing/connect/shell (libadb-android lives only here)
  Pairing.kt           notification where you type the pairing code
  Danger.kt            protected-apps list for debloat
  Prefs.kt             saved settings
```
