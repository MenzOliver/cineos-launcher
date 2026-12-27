# Create your free TMDB token

[Português](../tmdb.md) · **English**

The CineOS catalog comes from [TMDB](https://www.themoviedb.org), a movie and series database kept by its community. Each person uses their own token. It is free for personal, non-commercial use. [TMDB rules](https://developer.themoviedb.org/docs/faq)

## 1. Request access

Do this on a computer or a phone.

1. Create an account at [themoviedb.org/signup](https://www.themoviedb.org/signup) and confirm your e-mail.
2. Open [Settings → API](https://www.themoviedb.org/settings/api).
3. Request a key for personal use and accept the terms.
4. Fill in the form. TMDB asks for the type of use, a name, an address and a summary. You can answer something like this:
   - **Name:** CineOS
   - **Address:** the one of this repository
   - **Summary:** Personal use of CineOS, an open source launcher for Fire TV, to browse the catalog on my TV.

## 2. Copy the right token

The same page now shows two codes. CineOS uses the **API Read Access Token**, the long one that starts with `eyJ`. The **API Key**, with 32 characters, does not work here.

The token gives access to TMDB in your name. Do not publish it or send it to anyone.

## 3. Pair the TV with your phone

From 1.3.0-beta.4 on, choose **Connect TMDB → Use QR code** at the end of the tutorial, or open the clock at the top of the screen and go to **Settings → Catalog → TMDB token**. In 1.3.0-beta.3 there is only typing, explained at the end of this section. The sample-title screen also opens setup.

1. Connect your phone to the same trusted home network as the TV.
2. Scan the QR code shown by CineOS. It opens a page hosted temporarily on the TV itself, with a link to TMDB's own account/API page.
3. Copy the API Read Access Token from TMDB (not the shorter API Key). Return to the pairing page, paste the token, and choose **Connect TV**.
4. CineOS verifies and stores the token encrypted on the TV, then closes the pairing server. You can close the phone page.

The QR expires in five minutes and is valid for one successful pairing. The local HTTP connection is not encrypted, so do not use it on guest or public Wi-Fi. Never enter your TMDB password on the pairing page.

If your network blocks phone-to-TV connections or you cannot scan the QR, choose **Enter manually** instead. You can use the TV keyboard or the official Amazon Fire TV remote app's keyboard. Do not put the token in chat or shell history.


## Optional: your TMDB account

In **Settings → Catalog → TMDB account**, you can link your account so that ratings, favorites and your list are the same on the TV and on the website. The authorization opens in the Fire TV browser. The diary, the notes and the marathons stay only on the TV.

## Optional: open at the right title

With a free [Streaming Availability](https://developers.movieofthenight.com) key, **Watch** opens the page of the title on Netflix, Disney+ and Apple TV. Enter it in **Settings → Catalog → Open at the right title**. CineOS stops at 950 requests a month, a little before the free limit.

## If it does not work

| Message on the TV | What to do |
| --- | --- |
| Paste the whole API Read Access Token | The text has a space or a line break. Copy it again |
| TMDB refused the token | Check that it is the long token and not the API Key with 32 characters |
| No connection to TMDB | Check the internet connection of the TV |
| TMDB limited the requests | Wait a minute and try again |
