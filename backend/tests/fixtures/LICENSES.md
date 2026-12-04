# Fixture licences

## Generated fixtures

Every generated audio fixture comes from `generate.py`: click tracks at 90, 120, 128 and 174 BPM, a music-like chord loop, a sine clip, a noise clip and a 20-minute silent file. They are written to the git-ignored `generated/` directory, are not committed and carry no third-party rights.

## CC0 genre clips (#11)

Each file in `cc0/` is a 30-second mono Ogg Vorbis excerpt cut from the middle of a recording whose own page says it is CC0, the Creative Commons CC0 1.0 Universal public domain dedication. The licence was read on each page on 2026-12-04. Freesound pages show "Creative Commons 0" linked to `creativecommons.org/publicdomain/zero/1.0/`. Commons file pages show "This file is made available under the Creative Commons CC0 1.0 Universal Public Domain Dedication"; their only other licence link is the site footer's CC BY-SA 4.0 for page text.

Where each clip came from:

- Freesound clips were cut from the "hq" preview MP3 (`cdn.freesound.org/previews/...`), which needs no login.
- Commons clips were cut from the original upload (`upload.wikimedia.org/...`).

The expected genre is a human label taken from the work's title, description and tags. It is one of the 15 top-level Discogs genres as the Genre Discogs400 model spells them. `tests/integration/test_analyzer_fixtures.py` reads this table and checks that the analyzer's `top_genre` matches.

| File | Source | Licence | Expected genre |
|---|---|---|---|
| `cc0/electronic-acid-house-doctor-dreamchip.ogg` | [Doctor_Dreamchip, "Arturia Acid - 2019-02-04"](https://freesound.org/people/Doctor_Dreamchip/sounds/458557/), from 1:58 | CC0 1.0 | Electronic |
| `cc0/electronic-minimal-techno-rutgermuller.ogg` | [RutgerMuller, "Minimal Techno Random Basic 1"](https://freesound.org/people/RutgerMuller/sounds/51251/), from 2:07 | CC0 1.0 | Electronic |
| `cc0/electronic-electro-house-rutgermuller.ogg` | [RutgerMuller, "ElectroHouse Cheesy"](https://freesound.org/people/RutgerMuller/sounds/51278/), from 0:16 | CC0 1.0 | Electronic |
| `cc0/electronic-radiant-gift-nolan-capek.ogg` | [Nolan Čapek, "Radiant Gift"](https://commons.wikimedia.org/wiki/File:Radiant_Gift_by_Nolan_%C4%8Capek.ogg), from 2:31 | CC0 1.0 | Electronic |
| `cc0/classical-chopin-waltz-op64-3-diana-hughes.ogg` | [Diana Hughes (Musopen), Chopin, Waltz in A-flat major, Op. 64 No. 3](https://commons.wikimedia.org/wiki/File:Chopin-waltz-in-a-flat-major-op-64-no-3-by-Diana-Hughes.ogg), from 1:17 | CC0 1.0 | Classical |
| `cc0/classical-chopin-mazurka-op50-1-musopen.ogg` | [Musopen, Chopin, Mazurka Op. 50 No. 1](https://commons.wikimedia.org/wiki/File:Chopin_-_Mazurka-op-50-no-1.ogg), from 1:10 | CC0 1.0 | Classical |
| `cc0/classical-mozart-figaro-overture-musopen.ogg` | [Musopen, Mozart, The Marriage of Figaro (overture)](https://commons.wikimedia.org/wiki/File:Mozart,_The_Marriage_of_Figaro_(overture).ogg), from 1:45 | CC0 1.0 | Classical |
| `cc0/classical-grieg-anitras-dance-musopen.ogg` | [Musopen Symphony Orchestra, Grieg, Peer Gynt Suite No. 1, III. Anitra's Dance](https://commons.wikimedia.org/wiki/File:Grieg,_Peer_Gynt_Suite_No._1,_Op._46_-_III._Anitra%27s_Dance.ogg), from 1:45 | CC0 1.0 | Classical |
| `cc0/rock-hardcore-punk-intro-ar503.ogg` | [AR503, "HARDCORE PUNK INTRO"](https://freesound.org/people/AR503/sounds/450283/), from 0:28 | CC0 1.0 | Rock |
| `cc0/rock-song-short28-bainmack.ogg` | [bainmack, "Rock_song_short28"](https://freesound.org/people/bainmack/sounds/678218/), from 0:21 | CC0 1.0 | Rock |
| `cc0/rock-metal-song-short15-bainmack.ogg` | [bainmack, "Metal_Song_Short15"](https://freesound.org/people/bainmack/sounds/614732/), from 0:06 | CC0 1.0 | Rock |
| `cc0/rock-punk-rock-short31-bainmack.ogg` | [bainmack, "Punk_Rock_Short31"](https://freesound.org/people/bainmack/sounds/679186/), from 0:16 | CC0 1.0 | Rock |
| `cc0/jazz-at-the-park-manwithmetalpig.ogg` | [Manwithmetalpig, "Jazz at the park"](https://commons.wikimedia.org/wiki/File:Jazz_at_the_park.ogg), from 1:28 | CC0 1.0 | Jazz |

### Tried and left out

Four more CC0 clips were cut the same way and run through the analyzer in CI on 2026-12-04. The analyzer did not give them their human label, so they are not fixtures and are not committed:

- Mesostic, ["Friendly Evil Gangsta Synth Hip Hop"](https://commons.wikimedia.org/wiki/File:Friendly_Evil_Gangsta_Synth_Hip_Hop.ogg): labelled Hip Hop, analysed as Electronic (Juke).
- shortiefoeva2, ["Peaceful Hip Hop"](https://freesound.org/people/shortiefoeva2/sounds/411080/): labelled Hip Hop, analysed as Electronic (Downtempo).
- klaudux, ["Hip Hop beat Chill, calm, music"](https://freesound.org/people/klaudux/sounds/264081/): labelled Hip Hop, analysed as Electronic (Downtempo). Hip Hop (Horrorcore) came second.
- FrankyBoomer, ["Jazz loop"](https://freesound.org/people/FrankyBoomer/sounds/261100/): labelled Jazz, analysed as Electronic (Downtempo).

All four are instrumental beats made in a DAW, with no rap or live band. Hip Hop has no fixture yet, and Jazz has only one clip. A CC0 rap track with vocals would be the next one to try.
