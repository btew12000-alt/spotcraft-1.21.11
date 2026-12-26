package com.spotcraft;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.sound.sampled.*;
import javazoom.jl.decoder.*;

/** Plays MP3/WAV files (or direct links to them) through the PC speakers. */
final class LocalMusic {
    final Path music, lists;
    private final Consumer<String> say;
    private List<String> queue = new ArrayList<>();
    private int index;
    private volatile Track track;
    private volatile int volume = 70;

    LocalMusic(Path dir, Consumer<String> say) throws IOException {
        this.say = say;
        music = Files.createDirectories(dir.resolve("music"));
        lists = Files.createDirectories(dir.resolve("playlists"));
    }

    static String time(long ms) { return String.format("%d:%02d", ms / 60000, ms / 1000 % 60); }

    private static boolean isUrl(String s) { return s.startsWith("http://") || s.startsWith("https://"); }

    private static String label(String s) {
        if (!isUrl(s)) return Path.of(s).getFileName().toString();
        int hash = s.indexOf('#'); // song title is kept after the #
        return hash < 0 ? s : java.net.URLDecoder.decode(s.substring(hash + 1), java.nio.charset.StandardCharsets.UTF_8);
    }

    List<String> files() throws IOException {
        try (Stream<Path> s = Files.walk(music)) {
            return s.filter(Files::isRegularFile).map(Path::toString)
                    .filter(n -> n.toLowerCase().endsWith(".mp3") || n.toLowerCase().endsWith(".wav"))
                    .sorted().toList();
        }
    }

    private static final String API = "https://api.audius.co/v1/tracks/";

    /** Free search on Audius (no account). The results become the queue. */
    private List<String> online(String query) throws IOException {
        var enc = java.nio.charset.StandardCharsets.UTF_8;
        var c = (java.net.HttpURLConnection) URI.create(API + "search?app_name=spotcraft&query="
                + java.net.URLEncoder.encode(query, enc)).toURL().openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(15_000);
        if (c.getResponseCode() != 200) throw new IOException("Audius search failed (" + c.getResponseCode() + ")");
        List<String> found = new ArrayList<>();
        try (var in = new InputStreamReader(c.getInputStream(), enc)) {
            for (var e : com.google.gson.JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("data")) {
                var t = e.getAsJsonObject();
                String title = t.get("title").getAsString() + " - " + t.getAsJsonObject("user").get("name").getAsString();
                found.add(API + t.get("id").getAsString() + "/stream?app_name=spotcraft#"
                        + java.net.URLEncoder.encode(title, enc));
                if (found.size() == 10) break;
            }
        }
        if (found.isEmpty()) throw new IOException("No song found for: " + query);
        return found;
    }

    synchronized String play(String query) throws IOException {
        List<String> all = files();
        for (int i = 0; i < all.size(); i++) {
            if (label(all.get(i)).toLowerCase().contains(query.toLowerCase())) {
                queue = new ArrayList<>(all);
                return playAt(i);
            }
        }
        queue = online(query);
        return playAt(0);
    }

    synchronized String url(String link) throws IOException {
        if (!isUrl(link)) throw new IOException("Link must start with http:// or https://");
        queue = new ArrayList<>(List.of(link));
        return playAt(0);
    }

    synchronized String enqueue(String query) throws IOException {
        for (String f : files()) if (label(f).toLowerCase().contains(query.toLowerCase())) {
            queue.add(f);
            return "Queued: " + label(f);
        }
        String song = online(query).get(0);
        queue.add(song);
        return "Queued: " + label(song);
    }

    private String playAt(int i) {
        stopTrack();
        index = i;
        track = new Track(queue.get(i));
        track.start();
        return "Playing: " + label(queue.get(i));
    }

    private void stopTrack() {
        if (track != null) {
            track.stopped = true;
            track.interrupt();
            track = null;
        }
    }

    private Track active() throws IOException {
        Track t = track;
        if (t == null) throw new IOException("Nothing is playing");
        return t;
    }

    synchronized String stop() { stopTrack(); return "Stopped"; }
    String pause() throws IOException { active().paused = true; return "Paused"; }
    String resume() throws IOException { active().paused = false; return "Resumed"; }
    String now() throws IOException { Track t = active(); return "Now: " + label(t.source) + " at " + time((long) t.position); }
    String setVolume(int v) { volume = v; return "Volume " + v + "%"; }

    String seek(int seconds) throws IOException {
        Track t = active();
        long target = Math.max(0, (long) t.position + seconds * 1000L);
        t.seekTo = target;
        return "Jumped to " + time(target);
    }

    synchronized String next() throws IOException {
        if (queue.isEmpty()) throw new IOException("Queue is empty");
        return playAt((index + 1) % queue.size());
    }

    synchronized String previous() throws IOException {
        if (queue.isEmpty()) throw new IOException("Queue is empty");
        return playAt((index - 1 + queue.size()) % queue.size());
    }

    private Path list(String name) {
        return lists.resolve(name.replaceAll("[^\\p{L}\\p{N} _-]", "_") + ".txt");
    }

    String save(String name) throws IOException {
        Track t = active();
        Files.write(list(name), List.of(t.source), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return "Saved " + label(t.source) + " to " + name;
    }

    synchronized String playPlaylist(String name) throws IOException {
        if (!Files.exists(list(name))) throw new IOException("No playlist named " + name);
        queue = new ArrayList<>(Files.readAllLines(list(name)));
        if (queue.isEmpty()) throw new IOException("Playlist is empty");
        return playAt(0);
    }

    /** A decoder that returns 16-bit little-endian PCM in small chunks. */
    private interface Pcm extends Closeable {
        AudioFormat format();
        byte[] next() throws Exception;
    }

    private static InputStream open(String source) throws IOException {
        if (!isUrl(source)) return new BufferedInputStream(Files.newInputStream(Path.of(source)));
        var c = URI.create(source).toURL().openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(15_000);
        return new BufferedInputStream(c.getInputStream());
    }

    private static Pcm decoder(String source) throws Exception {
        return source.toLowerCase().split("\\?")[0].endsWith(".wav") ? wav(source) : mp3(source);
    }

    private static Pcm wav(String source) throws Exception {
        AudioInputStream raw = AudioSystem.getAudioInputStream(open(source));
        AudioFormat f = raw.getFormat();
        AudioFormat out = new AudioFormat(f.getSampleRate(), 16, f.getChannels(), true, false);
        AudioInputStream in = AudioSystem.getAudioInputStream(out, raw);
        return new Pcm() {
            public AudioFormat format() { return out; }
            public byte[] next() throws IOException {
                byte[] b = in.readNBytes(out.getFrameSize() * 1024);
                return b.length == 0 ? null : b;
            }
            public void close() throws IOException { in.close(); }
        };
    }

    private static Pcm mp3(String source) throws Exception {
        InputStream in = open(source);
        Bitstream bits = new Bitstream(in);
        Decoder dec = new Decoder();
        SampleBuffer first = frame(bits, dec);
        if (first == null) { in.close(); throw new IOException("Not a playable MP3"); }
        AudioFormat out = new AudioFormat(first.getSampleFrequency(), 16, first.getChannelCount(), true, false);
        return new Pcm() {
            private byte[] pending = bytes(first);
            public AudioFormat format() { return out; }
            public byte[] next() throws Exception {
                if (pending != null) { byte[] b = pending; pending = null; return b; }
                SampleBuffer s = frame(bits, dec);
                return s == null ? null : bytes(s);
            }
            public void close() throws IOException { in.close(); }
        };
    }

    private static SampleBuffer frame(Bitstream bits, Decoder dec) throws Exception {
        Header h = bits.readFrame();
        if (h == null) return null;
        SampleBuffer s = (SampleBuffer) dec.decodeFrame(h, bits);
        bits.closeFrame();
        return s;
    }

    private static byte[] bytes(SampleBuffer s) {
        short[] in = s.getBuffer();
        byte[] out = new byte[s.getBufferLength() * 2];
        for (int i = 0; i < s.getBufferLength(); i++) {
            out[i * 2] = (byte) in[i];
            out[i * 2 + 1] = (byte) (in[i] >> 8);
        }
        return out;
    }

    private final class Track extends Thread {
        final String source;
        volatile boolean paused, stopped;
        volatile long seekTo = -1;
        volatile double position;

        Track(String source) {
            super("SpotCraft-audio");
            setDaemon(true);
            this.source = source;
        }

        @Override
        public void run() {
            try {
                long from = 0;
                while (!stopped) {
                    from = playFrom(from);
                    if (from < 0) break;
                }
                synchronized (LocalMusic.this) {
                    if (!stopped && track == this) {
                        if (index + 1 < queue.size()) say.accept(playAt(index + 1));
                        else track = null;
                    }
                }
            } catch (InterruptedException ignored) {
                // stopped by the player
            } catch (Exception e) {
                if (!stopped) say.accept("Can't play " + label(source) + ": " + e.getMessage());
            }
        }

        /** Returns a new position if the player seeked, or -1 when the song ends. */
        private long playFrom(long from) throws Exception {
            try (Pcm pcm = decoder(source)) {
                AudioFormat f = pcm.format();
                double bytesPerMs = f.getFrameSize() * f.getFrameRate() / 1000.0;
                position = 0;
                try (SourceDataLine line = AudioSystem.getSourceDataLine(f)) {
                    line.open(f);
                    line.start();
                    byte[] b;
                    while (!stopped && (b = pcm.next()) != null) {
                        if (seekTo >= 0) { long t = seekTo; seekTo = -1; return t; }
                        double length = b.length / bytesPerMs;
                        if (position + length <= from) { position += length; continue; }
                        while (paused && !stopped && seekTo < 0) { line.stop(); Thread.sleep(50); }
                        line.start();
                        double gain = volume / 100.0;
                        for (int i = 0; i + 1 < b.length; i += 2) {
                            int v = (int) ((short) ((b[i] & 255) | (b[i + 1] << 8)) * gain);
                            b[i] = (byte) v;
                            b[i + 1] = (byte) (v >> 8);
                        }
                        line.write(b, 0, b.length);
                        position += length;
                    }
                    if (!stopped) line.drain();
                }
            }
            return -1;
        }
    }
}
