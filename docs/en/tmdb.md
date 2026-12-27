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

## 3. Enter it on the TV

The first time, the tutorial has a button for this. Later, go up to the bar at the top of CineOS, open the **clock** and choose **Settings → Catalog → TMDB token**. While there is no token, the sample titles also have a **Set up TMDB** button. Fill in the field and choose **Connect**. The token is long, so it is worth avoiding the keyboard on the screen:

- **From your phone.** The **Amazon Fire TV** app, for Android and iPhone, has a keyboard. Copy the token on the phone, leave the field open on the TV and paste it.
- **From your computer.** If you installed through ADB, leave the field open on the TV and send the token:

  ```sh
  adb shell input text 'PASTE_THE_TOKEN_HERE'
  ```

CineOS checks the token right away and stores it encrypted on the TV. It stays there when you update the app.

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
