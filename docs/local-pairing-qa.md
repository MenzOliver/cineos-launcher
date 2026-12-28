# Local TMDB pairing: verification plan

Phone pairing is part of CineOS since 1.3.0-beta.4, a pre-release. No real TMDB credential is used by the automated checks or stored in this repository. What was checked in each published version is in its [release notes](https://github.com/MenzOliver/cineos-launcher/releases).

## Automated checks

The local HTTP server tests use only fake credentials and a loopback address. They exercise the browser form, wrong URL, wrong host and origin, validation failure, successful one-time commit and replay, expiry, network loss and cancellation during validation. The Android application is built separately; JVM tests do not prove TV lifecycle, QR-camera scanning, or Android Keystore behavior.

The `pairing-window` suite of `MarathonCheck` runs on an emulator or on a TV without a token. It walks the tutorial with the keys of the remote, reads the QR code on the screen, plays the phone over the address of the TV and answers for TMDB with a made-up token. It checks Back, leaving the page, a refused token, the accepted one, the tutorial moving on by itself, the closed server, and that no file of the app has the token in readable form.

## Physical Fire TV + phone

Use an isolated candidate, not the daily installation. Build with gradlew :app:assembleRelease -PisolatedPairingTest=true (or :app:assembleDebug) to get CineOS QR Test (package io.github.menzoliver.cineos.pairingtest) alongside existing installs. Record the candidate commit and APK hash. Never uninstall the personal CineOS or expose tokens in screenshots or logs.

1. Confirm both devices are on the same trusted home LAN, start pairing from the catalog tutorial and Settings, scan the QR on an Android and/or iOS browser, and check the page is readable. Cancel or wait five minutes and confirm the URL no longer works. Start again, turn off the TV network or background the app, and confirm the server closes.
2. With an existing **user-owned API Read Access Token**, submit a wrong token first, then the real one. Confirm the TV advances automatically, the phone confirms success, the old QR is dead, the real catalog loads, examples disappear, and the token survives app restart. Check that an update does not erase library or settings. The tester enters their credential only in the local page, never in chat or screenshots.
3. Separately, ask a willing nontechnical person with a phone but no API token to obtain one through the official TMDB site (without a PC), following the page. TMDB says API registration is not optimized for mobile, so this is a separate cold-start usability test. Record where help is needed, without collecting personal credentials. Existing-token pairing success does not establish phone-only registration success.
4. Verify manual token entry and fictional demo catalog still work when QR pairing is unavailable.
5. Install [Obtainium](https://github.com/ImranR98/Obtainium) on the supported Fire TV. A stable-only source should not offer the current beta; only opt in to prereleases for beta testing. Verify notification, remote navigation, the actual in-place update and data retention. Do not change release visibility, tags, signature or the currently public APK as part of these tests.

## Catalog without setup, from 1.3.0-beta.5 on

The `built-in-window` suite of `MarathonCheck` puts a made-up token where the one of the official APK would be. It checks that the tutorial ends without asking for a token, that the sample titles are gone, that the token of the viewer takes precedence, that removing it goes back to the one of the APK, and what the app says when TMDB refuses either one. It then asks for the same page twenty times, for a thousand different ones at once, and again after a made-up 429, and counts the requests that leave the TV. It does not reach TMDB. The JVM tests in `RequestPaceTest` follow the limit and the pauses for an hour of made-up time, and `TmdbKeyTest` checks that the build has the token of `tmdb.properties` only when it should, without showing it.

On a physical Fire TV, with the signed candidate:

1. Install it as new, on a TV or package without data. The catalog has to load without any setup, and the tutorial must not mention a token.
2. Install it over 1.3.0-beta.4 with a user token already entered. The library has to stay, and Settings, Catalog has to say that the user token is in use.
3. Enter a user token, confirm that the catalog still loads, and go back to the CineOS token.
4. Check the TMDB logo and notice in Settings, About.
5. Search for a title at a normal pace with the keyboard of the TV. The results come after a pause in the typing, or at once with the search key and the down arrow.
6. Go through Home, Films, Series and a few titles for some minutes. Nothing should seem to stop and wait, and no page should speak of too many requests.

## Public release gate

1.3.0-beta.5 was published as a pre-release after the automated checks on emulators. Its signed APK has not been opened on a physical Fire TV yet, so the six checks of the previous section are still to be done.

1.3.0-beta.4 was tested on a physical Fire TV with a phone, including scanning the QR code and going through the pairing flow, but not yet with a real TMDB token. The remaining checks above — real-token submission and catalog, cold-start registration by a nontechnical person, and the Obtainium physical update — have to pass before a version is called stable. No silent updates are promised; no proxy, remote relay or new backend is introduced. From 1.3.0-beta.5 on, the official APK brings a token of CineOS, and pairing is an advanced option. HTTP pairing is not encrypted, even on the LAN.

## Verification status, 2026-12-27

- Debug APK build: PASS. Isolated debug APK build: PASS.
- JVM suite: 6 tests, 0 failures, 0 errors, including concurrent submissions and QR encoding/decoding.
- Physical Fire TV and phone: the pairing flow was checked on a real device, including scanning the QR code, without a real TMDB token. The real TMDB catalog, cold-start mobile registration, and Obtainium physical update remain untested.
