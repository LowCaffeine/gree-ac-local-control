# AC Control

An Android app for controlling **Gree-compatible air conditioners** (Tadiran, Cooper & Hunter, Tosot, Trane, Innova, Proklima, Heiwa, Ekokai, Lessar, Wilfa, Argo, Daitsu, Copmax, Syen and Altech) directly over your home Wi‑Fi.
It talks to the AC's Wi‑Fi module over UDP (port 7000) on your local network: **no cloud, no account, no internet needed.**

Built with Kotlin + Jetpack Compose (Material 3). Android 8.0+ (minSdk 26), one universal APK.

> Not affiliated with, endorsed by, or supported by Gree Electric Appliances or any AC manufacturer.
> "Gree" is used only to describe protocol compatibility.

## Screenshots

<table>
  <tr>
    <td align="center" valign="top"><img src="docs/screenshots/home.png" width="190" alt="Home screen with one card per AC"><br><sub>Home</sub></td>
    <td align="center" valign="top"><img src="docs/screenshots/ac.png" width="190" alt="AC screen with temperature dial, mode and fan speed"><br><sub>AC controls</sub></td>
    <td align="center" valign="top"><img src="docs/screenshots/setup.png" width="190" alt="Add an AC: pick its hotspot and enter your home Wi-Fi"><br><sub>Add an AC</sub></td>
    <td align="center" valign="top"><img src="docs/screenshots/advanced.png" width="190" alt="Advanced settings open: swing, Turbo, Quiet, Sleep, light and more"><br><sub>Advanced settings</sub></td>
  </tr>
</table>

<sub>Screens from the app's design; network and AC names are examples.</sub>

## Supported units

ACs that use a **Gree-made Wi‑Fi module**, the kind normally set up with the Gree+ / EWPE Smart apps. Many brands sell units with these modules inside.

Tested on module firmware:

| Firmware | Encryption | Status |
|----------|------------|--------|
| V1.2.1   | AES‑ECB    | ✅ Works |
| V3.0.0   | AES‑GCM    | ✅ Works |

The app tries ECB first and falls back to GCM automatically. Other firmware versions may work but are untested.

## ⚠️ Don't update the Wi‑Fi module firmware

If the vendor app offers a firmware update for the AC's Wi‑Fi module, **decline it**. Newer firmware can change or lock down the local protocol, and an update can't be rolled back. This app contains no firmware update code and never asks the module to update.

## Features

- **Home screen:** one card per AC with mode, fan speed, setpoint, room temperature (when the unit reports it) and a power button. Pull down or tap ⟳ to search again.
- **Reorder:** press and hold a card to rearrange, then tap ✓ to save.
- **Remove an AC:** press and hold a card, then tap the red **−**. The AC stays away until you tap ⟳ while it's on your Wi‑Fi, or add it again. It keeps its name.
- **Rename:** open an AC and tap its name.
- **AC screen:** 270° temperature dial (drag the ring or use − / +), mode tiles (Auto, Cool, Dry, Fan, Heat) and fan speed (Auto, 1–5).
- **Advanced controls**, shown only when your unit supports them: vertical/horizontal swing, Turbo, Quiet, Sleep, display light, Ioniser (Health), Fresh air, X‑Fan (coil drying).
- **Add an AC (+):** lists nearby AC hotspots by signal strength and sends your home Wi‑Fi details to the module, then waits for it to join your network.
- **Local only:** device keys, names and last known IPs are stored on the phone. Status is polled every 5 s, only while the app is open.
- ACs are tracked by MAC address, so they keep working when the router hands out a new IP.
- **Finding ACs:** the app broadcasts a search. Because some routers and extenders don't pass broadcasts on, it also asks each address on your network when you tap ⟳ or add an AC, and about once a minute while an AC is offline on a Wi‑Fi where your ACs have answered before.
- **Wear OS companion (optional):** list, dial with rotary or touch-bezel control, mode, fan and advanced settings. The watch is a remote for the phone app: it asks the phone, and the phone talks to the ACs.

## Install

1. Download the latest `AC-Control-vX.Y.apk` from the [Releases page](https://github.com/LowCaffeine/gree-ac-local-control/releases).
2. Open the APK on your phone. Android will ask you to **allow installing unknown apps** for your browser or file manager:
   *Settings → Apps → Special app access → Install unknown apps →* (your browser / Files app) *→ Allow from this source.*
3. Install, then turn the permission back off if you like.
4. Google Play Protect may show a warning because the app isn't from the Play Store. Choose *Install anyway* if you trust the build (or build it yourself, see below).

Your phone needs to be on the **same Wi‑Fi network** as the ACs.

### Wear OS (optional)

> The Wear OS APK on the Releases page is built separately. Its source code is not included in this repository.

The watch works through the phone app, so install **the same version on both**. The phone must be on the same Wi‑Fi as the ACs.

Download `AC-Control-WearOS-vX.Y.apk` from the same Releases page, turn on *Developer options → Wireless debugging* on the watch, then from a computer with `adb` on the same Wi‑Fi:

```sh
adb pair WATCH_IP:PAIRING_PORT      # shown under "Pair new device"
adb connect WATCH_IP:PORT           # shown on the Wireless debugging screen
adb -s WATCH_IP:PORT install -r AC-Control-WearOS-vX.Y.apk
```

### Permissions

| Permission | Why |
|------------|-----|
| Internet, network/Wi‑Fi state, multicast | UDP to the ACs on your local network |
| Location (precise) / Nearby Wi‑Fi devices | Android requires it to list nearby AC hotspots and read the current Wi‑Fi name. Controlling ACs works without it |

## Adding an AC to your Wi‑Fi

### In the app (recommended)

1. Put the AC in pairing mode. On many remotes: hold **MODE + WiFi** until it beeps.
2. Turn on **Location** on the phone. Android hides nearby Wi‑Fi networks from apps while it's off.
3. In the app tap **+**, pick the AC's hotspot, enter your **2.4 GHz** Wi‑Fi name and password, then tap Connect.
4. The phone briefly joins the AC hotspot, sends your Wi‑Fi details, returns to your Wi‑Fi and waits (up to 90 s) for the AC to appear.

If an AC stops connecting, for example after a Wi‑Fi password change, add it again the same way. You don't need to remove it first, and it keeps its name.

If the hotspot isn't listed, wait two minutes and tap *Search again* (Android limits how often apps can search), or type its name.

### Manual method (UDP)

If the app can't do it on your phone, you can send the Wi‑Fi details yourself. No vendor app or account is needed.

1. Put the AC in pairing mode (see above). It starts its own hotspot, named either 8 hex characters (e.g. `a1b2c3d4`) or `GR-AC_xxxx_…`.
2. Connect a phone or laptop to that hotspot. The default password is **`12345678`**.
3. Send this JSON as **one UDP packet** to **`192.168.1.1`, port `7000`** (replace the placeholders):

   ```json
   {"psw":"YOUR_WIFI_PASSWORD","ssid":"YOUR_WIFI_NAME","t":"wlan"}
   ```

   Linux / macOS:

   ```sh
   echo -n '{"psw":"YOUR_WIFI_PASSWORD","ssid":"YOUR_WIFI_NAME","t":"wlan"}' | nc -u -w 3 192.168.1.1 7000
   ```

   Windows PowerShell:

   ```powershell
   $u = New-Object Net.Sockets.UdpClient
   $b = [Text.Encoding]::UTF8.GetBytes('{"psw":"YOUR_WIFI_PASSWORD","ssid":"YOUR_WIFI_NAME","t":"wlan"}')
   [void]$u.Send($b, $b.Length, '192.168.1.1', 7000); $u.Close()
   ```

   On Android you can use any "UDP sender" app.

4. A successful send gets the reply `{"t":"ret","r":200}`. The module then leaves hotspot mode and joins your Wi‑Fi.
5. Reconnect your phone to your home Wi‑Fi, open AC Control and pull down to search.

Notes:
- The modules only join **2.4 GHz** networks.
- If your password contains `/` or `"`, keep the JSON exactly as above (no `\/` escaping). Some modules don't understand escaped slashes.

## Build from source

Requirements:

- JDK 17
- Android SDK 35
- Gradle 8.14.3 (the repository has no Gradle wrapper)

Then either:

- **Android Studio:** open this folder and choose *Build → Build APK(s)*. Studio generates the Gradle wrapper if it's missing.
- **Command line:** set `sdk.dir` in `local.properties` (git‑ignored), then run `gradle assembleRelease`.

### Release signing (maintainers)

Signing keys are never stored in the repo. Either:

- **Locally:** copy `keystore/keystore.properties.example` to `keystore/keystore.properties`, fill it in and put your `.jks` next to it (both are git‑ignored), or
- **CI:** `.github/workflows/release.yml` builds a signed APK using these repository secrets: `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`. Pushing a tag like `v2.7` builds the APK and attaches it to a GitHub Release.

Keep your keystore safe: Android only installs an update over the existing app if it's signed with the same key.

## Tests

`core/src/test/.../GreeClientTest.kt` runs the client over real UDP against `tools/fake_ac.py`, a fake AC written with Python's `cryptography` package (one ECB unit, one GCM‑only unit). The UDP tests are skipped unless the ports are set:

```sh
python3 tools/fake_ac.py 17000 ecb aabbcc000001 &
python3 tools/fake_ac.py 17001 gcm aabbcc000002 &
FAKE_AC_ECB=17000 FAKE_AC_GCM=17001 gradle testReleaseUnitTest
```

## Protocol summary

Source: `core/src/main/java/dev/accontrol/gree/`

- AES‑128‑ECB with the generic key `a3K8Bx%2r8Y7#xDh`, PKCS7, Base64 (older modules).
- AES‑128‑GCM with the generic GCM key, fixed nonce and AAD `qualcomm-test` (newer modules).
- Messages: `scan`, `bind`, `status`, `cmd`, `wlan`. After `bind` each module returns its own device key, which the app saves on your phone (Android backup may include it).
- If a status or command gets no answer, the app searches again (updating the IP), re‑binds and retries once.

## Extras

`extras/windows-web-controller/` is a small, separate PowerShell script that serves a control page to phones on your Wi‑Fi from a Windows PC (run `Start AC Control.bat`). It supports the ECB firmware only.

## Credits

This app is built on protocol research shared by the community:

- [tomikaa87/gree-remote](https://github.com/tomikaa87/gree-remote): protocol documentation and reference client
- [cmroche/greeclimate](https://github.com/cmroche/greeclimate): reference implementation for the newer (GCM) modules and decryption details

## License

[MIT](LICENSE) © 2026 lowcaffeine
