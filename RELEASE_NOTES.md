## What's new in 1.1.52

- Fixed: a release with only Japanese and English sound could pass as a French dub, because subtitle flags and audio offered as a separate download were read as its sound.
- The sound is now checked in the video file itself (MKV and MP4): once the start of a download arrives, its audio tracks are read. This applies to titles whose sorting profile asks for a dub.
- When the wanted sound is not there, a release the app chose is removed and another one is looked for. One you picked yourself stays, and you are told what it holds.
- Releases that name the wanted sound now go before ones that only may have it.
- French releases marked MULTi are recognised as having French sound.
