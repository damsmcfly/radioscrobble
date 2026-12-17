# radioscrobble

Internet radio for Android that remembers what you heard. Pick a station, follow every track it plays, scrobble it all to Last.fm and/or ListenBrainz, and play it on your UPnP/DLNA speakers.

## Features

- **Curated stations**: about 180 independent, public and college radios built in, with logos, locations, formats and genres
- **Browse your way**: A–Z list with letter index, tiles or rows, and a favorites view you can reorder
- **Search by filters**: country, format (or your favorites) and genre
- **Your own stations**: add any stream by URL, with a logo found on the station website
- **Now playing**: full-screen card with artwork, artist, album and Last.fm stats
- **Scrobbling**: Last.fm and ListenBrainz (official or self-hosted server)
- **History**: your last 500 listens across all stations
- **Speakers**: play on UPnP/DLNA renderers on your network
- **Alarm and sleep timer**: wake up to a station, fall asleep to another; the alarm survives reboots and updates
- **Light and dark themes**

## Get the app

Every push is built by GitHub Actions: open the latest successful run in the **Actions** tab and download the `radioscrobble-apk` artifact.

To build it yourself: `./gradlew assembleOpenDebug`

## Credits

- **[RadioUpnp](https://github.com/watea/RadioUpnp)** by Stéphane Treuchot: radioscrobble is a fork of it. UPnP/DLNA, alarm, sleep timer, the player and much more come from there.
- **[Scrobblerad.io](https://github.com/jbwharris/scrobblerad.io)** by James Harris: most of the station database (MIT License).
- **Deezer, iTunes and Last.fm**: artwork and track info.
- **[Last.fm](https://www.last.fm)** and **[ListenBrainz](https://listenbrainz.org)**: scrobbling.

## License

MIT, see [LICENSE](LICENSE).

© 2026 Damien Gosset · [www.sweeep.fr](https://www.sweeep.fr)
Based on RadioUpnp, © 2018–2026 Stéphane Treuchot.
