# Bloody Music

**The music and audiobooks that are already on your phone.** No account, no internet, no covers fetched from anywhere.

Version 0.1.0 · Android 10 or newer · under 1 MB · [the whole suite](../README.md)

## What it does

- Songs, albums, artists and folders, your own playlists, and books. One search over all of it.
- Big play, previous and next buttons, a bar to move through the song, the cover, and a small player under every list.
- A queue you can look at, reorder, take things out of and add to. Shuffle, and repeat none, all or one.
- Any folder can be a book (the `Audiobooks` folder and `.m4b` files already are): each one keeps its place and its speed, from 0.75 to 2×, with 30 seconds back and forward, and "Continue" at the top.
- A sleep timer, in minutes or at the end of the track, that fades out.
- Keeps playing with the screen off: notification, lock screen, headphone and Bluetooth buttons. Pauses when the headphones come out and for calls.
- A damaged file is named and skipped.
- Opens audio files sent by other apps. Playlists go in and out as M3U files.
- A tree for Android Auto (Continue, Playlists, Albums, Artists, Books). It has not been tried in a car.
- Light, dark or automatic. English, Spanish and Portuguese.

To put music on the phone, connect it to a computer with a cable and copy the files to the `Music` folder.

## Permissions

- **Music and audio** (**Storage** before Android 13): to find and play the files.
- **Change storage** (Android 10 only, part of the same question): that version does not count `.m4b` books as audio, and it has no system question for deleting a file.
- **Foreground service** and **stay awake**: so the music goes on with the screen off. Both are let go a few minutes after pausing.

No internet.

## Code

- `core/music.blood`: sorting that ignores accents, case and leading articles, grouping into albums, artists, folders and books, search, the queue with shuffle, positions inside a book, M3U. The operations of `bloody_call` are listed at the top.
- `java/`: `Library` (MediaStore), `Player` (queue, MediaPlayer, audio focus, sleep timer), `PlaybackService` and `Tree` (notification, buttons, Android Auto), `Store` (playlists, books, saved queue) and the three screens.

## Measured

Not measured yet.
