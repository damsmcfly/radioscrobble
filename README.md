# radioscrobble

Internet radio for Android that remembers what you heard. Pick a station, follow every track it plays, scrobble it all to Last.fm and/or ListenBrainz, play it on your UPnP/DLNA speakers, and wake up to your favorite station every morning.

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
- **Backup**: export your custom stations, favorites and settings to a file, and restore them on another phone
- **Light and dark themes**

## Get the app

Download the latest APK from the [Releases page](https://github.com/damsmcfly/radioscrobble/releases/latest) and open it on your phone. Android may ask you to allow installing apps from your browser or file manager.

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
