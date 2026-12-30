## What's new in 1.1.02

**Watching**
- More Jellyfin apps work with the library server: it also answers the older addresses many of them use.
- Arabic subtitles saved in older encodings are readable, and ASS/SSA subtitle files are listed.
- "Show 10.srt" is no longer taken as a subtitle of "Show 1".
- Episodes are in the right order (2 before 10), and new episodes get their names.
- A person's page shows only that person's titles.
- Large libraries open faster: each file is read once and remembered.

**Library and downloads**
- A show split over several folders ("Show S01", "Show S02") is one show.
- Monitored titles you already have in the library are found and not downloaded again.
- A torrent without peers no longer holds up the rest of the queue.
- Downloads run again after the server is restarted.
- .torrent links that redirect from http to https work.

**Reliability**
- Accounts and watch history survive a power loss.
- The library server recovers when the phone runs short of open files.
- Files with % in their name play through the Stremio library addon, which now answers only the home network.
- Beta versions are offered the next beta.
