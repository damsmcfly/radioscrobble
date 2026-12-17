# radioscrobble

An Android radio player built around a curated station database, with scrobbling.

## Features

- **Station database** — 180 stations built in (logos, locations, formats, genres), filterable by country, format and genre
- **Custom stations** — add your own by stream URL; they are stored in the same format as the built-in database
- **Now playing** — full-screen card with artwork (Deezer / iTunes), artist, album and Last.fm stats
- **Scrobbling** — Last.fm and ListenBrainz (official or self-hosted server)
- **History** — the last 500 listens of all stations, with artwork
- **Speakers** — play on UPnP/DLNA renderers on your network
- **Alarm and sleep timer**

## Build

The APK is built by GitHub Actions on every push: open the latest run in the **Actions** tab and download the `radioscrobble-apk` artifact.

Locally: `./gradlew assembleOpenDebug`

## License

MIT — see [LICENSE](LICENSE).
