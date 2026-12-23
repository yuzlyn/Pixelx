# Privacy Policy

Pixelx is local-first and does not include analytics, advertising SDKs, Firebase, Crashlytics, or Google Play Services runtime dependencies.

## Data Stored On Device

The app stores music library metadata, playlists, favorites, lyrics, preferences, playback state, artwork cache, and optional backup/restore data on the device.

## Network Access

Network features are optional and user-controlled:

- Navidrome/Subsonic and Jellyfin are used only after the user signs in to a self-hosted server. Those servers may receive the authentication, library, playback state, and play history requests needed for their protocols.
- MusicBrainz lookup runs only when the user requests enrichment for a track. The app sends that track's title and, when available, artist, album, and duration to the public MusicBrainz search API; applying a result stores the selected MusicBrainz identifiers locally.
- LRCLIB lyric lookup is used only when online lyrics are enabled.
- Deezer artist artwork lookup is used only when online artist images are enabled.
- ListenBrainz scrobbling is optional and disabled by default. It activates only after the user connects a ListenBrainz account with their own user token. While connected, the app submits listening activity (track title, artist, album, duration, listen timestamps, and MusicBrainz identifiers when available) to the configured ListenBrainz server for the playback sources the user has enabled — listenbrainz.org by default, or a user-supplied custom URL for self-hosted ListenBrainz-compatible servers such as Maloja; per-source toggles cover local files, Navidrome/Subsonic, and Jellyfin playback. Disconnecting stops submissions and deletes any queued listens. Last.fm is not supported.
- Both Stable and Alpha check GitHub Releases when you open Updates or tap Check. Daily checks are opt-in. Updates download from GitHub. No account or library data is sent; request headers include the app version.

Server credentials and preferences are stored locally. Pixelx does not sell user data.

## Custom LX Sources

Importing a URL contacts its host to fetch a script. File imports use the Android document picker. Scripts and the active selection are stored in app-private storage excluded from Android backup. Importing a script does not enable it. Tapping a source runs its code, which may make HTTP or HTTPS requests to destinations chosen by the author. Only enable scripts you trust. Prefer HTTPS, as HTTP traffic may be read or modified in transit.

Selecting an online catalog sends search terms and page numbers to that platform. The built-in catalog runs separately from imported scripts. Automatic platform switching is enabled by default. If a link request fails, Pixelx can search other supported catalogs using the title and artist. You can turn this off in Custom music sources. Online playback, preloading, and downloads (including retries) give the enabled script the platform, track metadata and requested quality. The player contacts the returned stream URL and may request artwork. Queue and playback history may retain track metadata after a script is disabled or deleted. Script updates require user action.

## Files And Media

Pixelx requests media/file permissions to scan and play local music, read artwork, edit metadata, and export/import user backups. LX downloads are saved to shared device storage in Music/Pixelx or a local folder you select. On startup Pixelx moves previously completed private LX downloads there. When saving LX tracks, Pixelx can request artwork and timed lyrics from the original catalog by track identifier and artwork URL. With LRCLIB enabled, a fallback lookup sends the song title and artist to LRCLIB. A one-time upgrade also checks existing LX downloads for missing tags. The app embeds available tags, artwork and lyrics in the music files. Other apps with media access can read these files. Removing an LX download also removes the local music file. Navidrome/Subsonic and Jellyfin downloads stay in the app’s private files area and are excluded from Android cloud backup and device transfer. If you select an export folder, additional copies are saved there. Removing an offline download does not delete exported files.

## Crash Reports

The app keeps crash logs locally for troubleshooting. It does not automatically upload crash reports.

## Contact

Open a GitHub issue for privacy questions that do not contain sensitive personal data.
