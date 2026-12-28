<p align="center">
  <img width="128" height="128" alt="radioscrobble-logo" src="https://github.com/user-attachments/assets/f0a3f499-bcd3-45e9-9c24-e6641bfe8ff6" />
</p>

# radioscrobble

Internet radio for Android that remembers what you heard. Pick a station, follow every track it plays, scrobble it all to Last.fm and/or ListenBrainz, play it on your UPnP/DLNA speakers, and wake up to your favorite station every morning.

## Features

- **Curated stations**: about 180 independent, public and college radios built in, with logos, locations, formats and genres
- **Browse your way**: A–Z list with letter index, tiles or rows, and a favorites view you can reorder
- **Search by filters**: country, format (or your favorites) and genre
- **Your own stations**: add any stream by URL
- **Now playing**: full-screen card with artwork, artist, album and Last.fm stats
- **Scrobbling**: Last.fm and ListenBrainz (official or self-hosted server)
- **History**: your last 500 listens across all stations
- **Speakers**: play on UPnP/DLNA renderers on your network
- **Alarm and sleep timer**: wake up to a station, fall asleep to another; the alarm survives reboots and updates
- **Backup**: export your custom stations, favorites and settings to a file, and restore them on another phone
- **Light and dark themes**

## Screenshots

<p align="center">
  <img src="https://github.com/user-attachments/assets/a9c1d456-ae53-408f-a846-fb6ec971ec34" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/de0d2649-c6cf-49af-b463-a86a0e7f8927" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/4ba4a23a-c767-40ae-8226-e617f2afbda6" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/305d6155-0be3-4193-bb87-d7d20d86d8d2" width="200" alt="radioscrobble screenshot">

</p>

<p align="center">
  <img src="https://github.com/user-attachments/assets/71915bec-df84-4776-a63d-a77386cb21bc" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/04b80e65-36a6-4380-a76b-a0a3ee48d51d" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/4f034e33-7096-482c-af6c-02e3b0246ab1" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/bb42d62d-004c-4cb7-a433-b8a3c7654923" width="200" alt="radioscrobble screenshot">
</p>

<p align="center">
  <img src="https://github.com/user-attachments/assets/9ca32bff-618c-492a-ae87-d82ddb699ee4" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/8814159f-8885-4cbf-a043-82d87eeb7ca0" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/57042e9d-636d-4f5e-9224-0808a769039f" width="200" alt="radioscrobble screenshot">
  <img src="https://github.com/user-attachments/assets/8ec031cf-b543-4599-8d47-5bfe99e6f892" width="200" alt="radioscrobble screenshot">
</p>

<p align="center">
  <img src="https://github.com/user-attachments/assets/666aa3d5-8bab-46e0-bf5f-438d68f5424e" width="200" alt="radioscrobble screenshot">
</p>

## Get the app

Download the latest APK from the [Releases page](https://github.com/damsmcfly/radioscrobble/releases/latest) and open it on your phone. Android may ask you to allow installing apps from your browser or file manager.

To build it yourself: `./gradlew assembleOpenDebug`

## Staying up to date

radioscrobble checks for a new release once a day and tells you when one is out. You can turn this off in Settings, or check yourself from the About page.

To get updates installed for you, use [Obtainium](https://github.com/ImranR98/Obtainium):

1. Install Obtainium.
2. Tap **Add App** and paste `https://github.com/damsmcfly/radioscrobble`.
3. Tap **Add**.

Obtainium will then install each new release as it comes out.

If you already installed radioscrobble from an APK, Obtainium updates it in place, and your stations and settings are kept.

## Credits

- **[RadioUpnp](https://github.com/watea/RadioUpnp)** by Stéphane Treuchot: radioscrobble is a fork of it. UPnP/DLNA, alarm, sleep timer, the player and much more come from there.
- **[Scrobblerad.io](https://github.com/jbwharris/scrobblerad.io)** by James Harris: most of the station database (MIT License).
- **Deezer, iTunes and Last.fm**: artwork and track info.
- **[Last.fm](https://www.last.fm)** and **[ListenBrainz](https://listenbrainz.org)**: scrobbling.

## License

MIT, see [LICENSE](LICENSE).

© 2026 Damien Gosset · [www.sweeep.fr](https://www.sweeep.fr)
Based on RadioUpnp, © 2018–2026 Stéphane Treuchot.
