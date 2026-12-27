# Install CineOS on Fire TV

**English** · [Português](../instalar.md)

## Let ChatGPT or Claude help you

Copy the prompt that matches your setup into ChatGPT or Claude. No technical experience required.

### I have a computer (Windows, macOS or Linux)

```text
Help me install CineOS on my Fire TV. I have a computer. Official installation guide: https://github.com/MenzOliver/cineos-launcher/blob/main/docs/en/install.md

First ask me which Fire TV model and Fire OS version I have, and which operating system my computer uses. CineOS requires Fire OS 7 or later and does not work on Vega OS. If compatible, guide me one step at a time. If you can access my computer and I authorize it, do the computer steps yourself: download the signed APK only from the official GitHub Releases page (including pre-releases), compare its SHA-256 with the release notes, install official Android Platform Tools if needed, connect via ADB on my local network and install the APK with adb install -r. Tell me exactly what to press on my TV to enable ADB debugging, find its IP address and approve the connection. Never uninstall an existing CineOS or erase its data. Stop if the signatures differ. Once CineOS opens, guide me through its tutorial and help me disable ADB debugging if I no longer need it. Do not ask me to share passwords or tokens in the chat.
```

### I don't have a computer (TV and phone)

```text
Help me install CineOS using only my Fire TV, its remote and my phone. Official installation guide: https://github.com/MenzOliver/cineos-launcher/blob/main/docs/en/install.md

First help me check my Fire TV model and Fire OS version. CineOS requires Fire OS 7 or later and does not work on Vega OS. If compatible, guide me one step at a time: install Downloader from the Amazon Appstore, enable installation from unknown apps only for Downloader, and give me the direct APK download URL from the official CineOS GitHub Releases page (including pre-releases). Help me type the address on my TV, install the APK, open CineOS and follow its tutorial. Do not suggest a computer, ADB, unofficial APK sites, disabling security protections or uninstalling an existing CineOS. If I cannot install Downloader or my device is incompatible, explain the limitation. Help me turn off Downloader's unknown-app permission afterward. Do not ask me to share passwords or tokens in the chat.
```

## Prefer to install manually?

**Requirements:** [Fire OS 7 or later](../../README.md#does-it-work-on-my-tv), not Vega OS. Download the signed APK from [official Releases](https://github.com/MenzOliver/cineos-launcher/releases).

### With a computer

1. On the TV, go to **Settings → My Fire TV → Developer options**. If missing, open **About** and press **OK** seven times on the device name. Enable **ADB debugging**.
2. On the TV, open **Settings → My Fire TV → About → Network** and note the IP address. Connect the computer to the same network.
3. Install [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools). Download the APK and compare its SHA-256 with the release notes (`Get-FileHash <APK>` on Windows or `shasum -a 256 <APK>` on macOS/Linux).
4. In a terminal, replace the IP and APK filename with your own:

   ```sh
   adb connect YOUR_TV_IP:5555
   adb install -r cineos-1.3.0-beta.3.apk
   ```

   Accept the debugging request on the TV; retry if necessary. Disable ADB debugging when finished if you no longer need it.

[Amazon's ADB guide](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device.html)

### Without a computer

1. Install **Downloader** from the Amazon Appstore.
2. In **Settings → My Fire TV → Developer options → Install unknown apps**, enable only Downloader. If Developer options are hidden, see step 1 above.
3. In Downloader, open the [official release page](https://github.com/MenzOliver/cineos-launcher/releases), or type the direct URL for the first beta:

   ```text
   https://github.com/MenzOliver/cineos-launcher/releases/download/v1.3.0-beta.3/cineos-1.3.0-beta.3.apk
   ```

4. Install and open CineOS. Disable Downloader's unknown-app permission afterward.

## First use

Open CineOS from **Your Apps & Channels**. Its tutorial helps you choose your language and country, learn the remote and set up your own [TMDB token](tmdb.md). Until then, the app shows fictional demo titles.

![A step of the tutorial](../imagens/en/tutorial.jpg)

To revisit it, go to **Settings → Tutorial** through the clock at the top of the screen. Optionally, [Home on Fire](https://github.com/toolicious/home-on-fire) can redirect the Home button on supported Fire OS 7 and 8 devices; it is a separate project.

## Update or troubleshoot

- Install updates over the previous version. **Do not uninstall first:** uninstalling erases your library.
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: signatures differ. Stop to avoid losing data.
- `INSTALL_FAILED_OLDER_SDK`: Fire OS 6 or earlier is unsupported.
- `device unauthorized`: approve the debugging request on the TV.
- ADB cannot connect: check the IP, local network and ADB setting.
- No Developer options or Android app support: check whether the device uses Vega OS.

To uninstall (and erase your CineOS library), open **Settings → Applications → Manage Installed Applications → CineOS → Uninstall**. The Amazon home screen is not replaced.
