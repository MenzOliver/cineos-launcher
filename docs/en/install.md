# Install on Fire TV

[Português](../instalar.md) · **English**

Before you start, check that your TV has [Fire OS 7 or later](../../README.en.md#does-it-work-on-my-tv).

## 1. Allow the installation on the TV

1. Open **Settings → My Fire TV → Developer options**.
2. If that item is missing, open **About** and press **OK** seven times on the name of the device.
3. Turn on **ADB debugging** to install from a computer, or **Install unknown apps** to install from an app on the TV itself.

The names change a little between system versions. [Step by step with pictures](https://www.aftvnews.com/how-to-find-show-unhide-reveal-developer-options-on-an-amazon-fire-tv-stick-fire-tv-cube-or-fire-tv-smart-tv/)

## 2. Install

### From a computer

1. Install the [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools), which include `adb`.
2. On the TV, find the IP address in **Settings → My Fire TV → About → Network**. The TV and the computer must be on the same network.
3. Download the APK from [Releases](../../../../releases) and run this, with your IP address and file name:

   ```sh
   adb connect YOUR_TV_IP:5555
   adb install -r cineos-1.3.0-beta.3.apk
   ```

4. The TV asks whether it should trust the computer. Accept, and run the command again if it failed.

On Windows, the script in this repository does the same and also prepares the app to open faster:

```powershell
.\scripts\Install-FireTv.ps1 -Device 'YOUR_TV_IP' -Apk .\cineos-1.3.0-beta.3.apk -Start
```

[Connecting to Fire TV through ADB](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device.html)

### On the TV itself

Install an app that downloads files from an address, such as Downloader, give it permission to install unknown apps, and open the address of the APK in Releases.

## 3. Check the file

Each version in Releases comes with the SHA-256 of the APK. To compare on Windows:

```powershell
Get-FileHash .\cineos-1.3.0-beta.3.apk
```

On a Mac or Linux, use `shasum -a 256 cineos-1.3.0-beta.3.apk`.

## 4. First use

1. Open CineOS in **Your Apps & Channels**.
2. The tutorial opens by itself. In it you can change the language and the country, see what each button does and enter your [TMDB token](tmdb.md). Until then, CineOS shows made-up sample titles in the place of the catalog.
3. If you want the Home button to open CineOS, install [Home on Fire](https://github.com/toolicious/home-on-fire) and choose CineOS as the destination. It is by another author, works on Fire OS 7 and 8 and has its own instructions. On Fire OS 7, the switch can take up to five seconds.

![A step of the tutorial, with what each button of the remote does](../imagens/en/tutorial.jpg)

To see the tutorial again, open the clock at the top of the screen and go to **Settings → Tutorial**.

When you are done, you can turn **ADB debugging** off.

## Update

Install the new version over the old one, in the same way. The library and the settings stay. Do not uninstall first, because that erases everything.

## Uninstall

**Settings → Applications → Manage Installed Applications → CineOS → Uninstall**. The Amazon home screen is never changed.

## If it does not work

| What you see | What to do |
| --- | --- |
| `INSTALL_FAILED_OLDER_SDK` | The TV has Fire OS 6 or earlier, which is not supported |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The CineOS on the TV was signed with another key, as when you build your own APK. Uninstalling solves it but erases the library |
| `device unauthorized` | Accept the debugging request on the TV screen |
| `adb` does not connect | Check the IP address, the network and whether **ADB debugging** is on |
| There are no **Developer options** with ADB | The TV may have Vega OS, which does not accept Android apps |
