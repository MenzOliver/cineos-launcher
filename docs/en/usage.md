# Use it with the remote

[Português](../usar.md) · **English**

| Button | What it does |
| --- | --- |
| Arrows | Move around the screen. Stopping on a tab opens its screen |
| **OK** | Opens the item in focus |
| Hold **OK** | Shows the options of an app or a title |
| **Back** | Undoes one step. On Home, goes back to the dock |
| **Menu** | On an app or a poster, shows the options, like holding **OK** |

## The bar at the top

Go up from the featured title to reach the tabs. On the right are the **search** and the **clock**, which opens the **Control Center**. That is where the CineOS **Settings** are, along with shortcuts to the network, the storage and the Amazon home screen. Holding **Menu** also opens the Control Center when the focus is not on an app or a poster.

## Home

- The dock shows your favorites or, without favorites, the first six apps. The featured area brings suggestions and does not change when you move through the apps.
- **Down** opens the rows. **Up** goes to the buttons of the featured title and then to the tabs.
- Hold **OK** on an app to favorite it, move it, put it in a category or hide it.

## Titles

- Hold **OK** on any poster to watch it, keep it on your list, log it or add it to a marathon.
- **Watch** shows where the title is available in your country, starting with the services you have installed. Hold **OK** on a service to save the exact address of the title.
- **My log** keeps the status, rating, favorite, progress and note. For series, the progress is the last episode you watched.
- **OK** on someone in the cast opens their filmography.

## After you watch

If you spend at least five minutes in the service, CineOS asks when you come back: **I finished it**, **I watched more than one episode**, **I stopped halfway** or **I did not watch it**. Finishing adds it to the diary, moves the series forward and completes the item in your marathons.

## Library

The tabs are **Want to watch**, **In progress**, **Watched**, **Favorites**, **Diary** and **All**. Next to them are **For you**, with suggestions by mood, the **Statistics** of each year and **How much time do you have?**, which finds what fits in your evening.

## Marathons

Create a collection from scratch, search for a franchise, use a built-in template or import a file. Importing needs a file picker, which Fire TV does not include. The spoiler-free mode hides what you have not watched yet.

The file is a JSON of up to 256 KiB, with 60 items at most. `kind` is `movie` or `tv`. `season` and `episode` go together, and `year` and `date` are optional. With `order` set to `manual`, the order of the file is kept. With `release`, the titles go by release date.

```json
{
  "format": "cineos-marathon",
  "version": 1,
  "name": "My marathon",
  "description": "One movie and one episode",
  "order": "manual",
  "items": [
    { "kind": "movie", "tmdbId": 330459, "title": "Rogue One", "date": "2016-12-14" },
    { "kind": "tv", "tmdbId": 83867, "title": "Andor", "season": 1, "episode": 1 }
  ]
}
```

## Settings

Open the clock at the top of the screen and choose **Settings**.

- **Background:** title art, **Ocean**, **Forest** or a picture of yours. The picture needs a file picker.
- **Screen order:** changes the order of the rows and the tabs. **OK** picks up a line, the arrows move it and **OK** drops it.
- **Apps:** creates categories and brings back the apps you have hidden.
- **Catalog:** the [TMDB token and account](tmdb.md) and the key to open at the right title. If you hid the sample titles, this is where they come back.
- **Language and country:** Portuguese or English, and the country of your streaming services and age ratings. **Automatic** follows the TV. Titles you have already saved keep the language they were saved in.
- **Library backup:** exports and restores as JSON or CSV. It needs a file picker, which Fire TV does not include.
- **Fire TV:** shortcuts to the Amazon home screen and to the settings of the device.
- **Tutorial:** shows the first steps again.
