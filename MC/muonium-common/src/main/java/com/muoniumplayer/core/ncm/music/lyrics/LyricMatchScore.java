package com.muoniumplayer.core.ncm.music.lyrics;

import java.util.Collections;
import java.util.List;

/** Offline candidate scoring. This is evidence about the recording, not proof of a lyric timeline. */
public final class LyricMatchScore {
    static final int MIN_ACCEPT_SCORE = 75;
    private static final double TITLE_MATCH_MIN_SIMILARITY = .70;
    private static final double ARTIST_MATCH_MIN_SIMILARITY = .62;
    private static final double ALBUM_MATCH_MIN_SIMILARITY = .72;

    enum Confidence { NONE, LOW, MEDIUM, HIGH }

    private LyricMatchScore() {}

    public static final class Target {
        final String title;
        public final String artist;
        final String album;
        public final long durationMillis;

        public Target(String title, String artist, String album, long durationMillis) {
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.durationMillis = Math.max(0L, durationMillis);
        }
    }

    public static final class Candidate {
        final List<String> titles;
        final List<String> artists;
        final String album;
        final long durationMillis;

        public Candidate(List<String> titles, List<String> artists, String album, long durationMillis) {
            this.titles = titles == null ? Collections.emptyList() : titles;
            this.artists = artists == null ? Collections.emptyList() : artists;
            this.album = album == null ? "" : album;
            this.durationMillis = Math.max(0L, durationMillis);
        }

        public static Candidate of(String title, List<String> artists, String album, long durationMillis) {
            return new Candidate(LyricMatchText.isBlank(title) ? List.of() : List.of(title),
                    artists, album, durationMillis);
        }
    }

    public static final class Result {
        public final int score;
        final boolean titleMatched;
        public final boolean artistMatched;
        public final Boolean albumMatched;
        public final double titleSimilarity;
        final double artistSimilarity;
        final double albumSimilarity;
        /** Zero means unknown, rather than returning a perfect multiplier for missing duration. */
        final double durationMultiplier;
        final boolean versionConflict;
        final Confidence confidence;
        private final String reason;

        private Result(int score, boolean titleMatched, boolean artistMatched, Boolean albumMatched,
                       double titleSimilarity, double artistSimilarity, double albumSimilarity,
                       double durationMultiplier, boolean versionConflict, Confidence confidence, String reason) {
            this.score = score;
            this.titleMatched = titleMatched;
            this.artistMatched = artistMatched;
            this.albumMatched = albumMatched;
            this.titleSimilarity = titleSimilarity;
            this.artistSimilarity = artistSimilarity;
            this.albumSimilarity = albumSimilarity;
            this.durationMultiplier = durationMultiplier;
            this.versionConflict = versionConflict;
            this.confidence = confidence;
            this.reason = reason;
        }

        public boolean accepted() {
            return confidence == Confidence.HIGH || confidence == Confidence.MEDIUM;
        }

        public String describe() {
            return "score=" + score + " confidence=" + confidence + " reason=" + reason
                    + " title=" + round(titleSimilarity)
                    + " artist=" + formatted(artistSimilarity)
                    + " album=" + formatted(albumSimilarity)
                    + " duration=" + (durationMultiplier <= 0.0 ? "n/a" : round(durationMultiplier));
        }

        private static String formatted(double score) {
            return score < 0 ? "n/a" : String.valueOf(round(score));
        }

        private static double round(double value) { return Math.round(value * 100.0) / 100.0; }
    }

    private static final java.util.regex.Pattern DIGITS = java.util.regex.Pattern.compile("[0-9]+");

    private static boolean conflictingTitleNumbers(String a, String b) {
        String left = LyricMatchText.simplified(a).strip();
        String right = LyricMatchText.simplified(b).strip();
        var l = DIGITS.matcher(left);
        var r = DIGITS.matcher(right);
        if (!l.find() || !r.find() || !l.replaceAll("#").equals(r.replaceAll("#"))) return false;
        var ln = DIGITS.matcher(left).results().map(m -> m.group().replaceFirst("^0+(?!$)", "")).toList();
        var rn = DIGITS.matcher(right).results().map(m -> m.group().replaceFirst("^0+(?!$)", "")).toList();
        return !ln.equals(rn);
    }

    public static Result evaluate(Target target, Candidate candidate) {
        if (target == null || candidate == null) {
            return new Result(0, false, false, null, 0.0, -1.0, -1.0, 0.0, false, Confidence.NONE, "missing-track");
        }

        LyricVersion.Title wanted = LyricVersion.read(target.title);
        double title = 0.0;
        String conflict = "";
        String unlabeledConflict = "";
        boolean numberConflict = false;
        int count = 0;
        for (String raw : candidate.titles) {
            if (++count > 12) break;
            if (LyricMatchText.isBlank(raw)) continue;
            LyricVersion.Title offered = LyricVersion.read(raw);
            double base = LyricMatchText.baseTitleSimilarity(wanted.base(), offered.base());
            String conflictKind = LyricVersion.conflict(wanted, offered);
            // An unmarked alias does not make a candidate for the same song's labeled live/cover recording safe.
            // Unrelated descriptive aliases, however, should not veto a compatible title.
            if (!conflictKind.isEmpty()) {
                if (base >= .80) {
                    if (!offered.marked()) unlabeledConflict = conflictKind;
                    else conflict = conflictKind;
                }
                continue;
            }
            if (conflictingTitleNumbers(wanted.base(), offered.base())) {
                numberConflict = true;
                continue;
            }
            title = Math.max(title, base);
        }

        if (conflict.isEmpty() && title < .80)
            conflict = numberConflict ? "title-number" : unlabeledConflict;

        boolean knowsArtist = LyricMatchText.hasArtist(target.artist) && LyricMatchText.hasArtists(candidate.artists);
        double artist = knowsArtist ? LyricMatchText.artistSimilarity(target.artist, candidate.artists) : -1.0;
        double album = knownAlbum(target.album) && knownAlbum(candidate.album)
                ? LyricMatchText.similarity(target.album, candidate.album) : -1.0;
        boolean albumMatches = album >= ALBUM_MATCH_MIN_SIMILARITY;
        boolean titleMatches = title >= TITLE_MATCH_MIN_SIMILARITY;
        boolean artistMatches = artist >= ARTIST_MATCH_MIN_SIMILARITY;
        boolean hasDuration = target.durationMillis > 0L && candidate.durationMillis > 0L;
        long gap = hasDuration ? Math.abs(target.durationMillis - candidate.durationMillis) : 0;
        long maxGap = hasDuration ? Math.max(2500L, Math.min(5500L,
                Math.round(Math.min(target.durationMillis, candidate.durationMillis) * .025))) : 0;
        double duration = hasDuration ? gap <= maxGap
                ? (gap <= 1000 ? 1.0 : 1.0 - .45 * (gap - 1000.0) / (maxGap - 1000.0))
                : 0.0 : 0.0;

        // Add only genuine corroboration; album mismatches are common on compilations / international releases.
        // Strong title + artist remains usable when album/duration are unavailable.
        double identity = 56 * title + 22 * Math.max(0.0, artist) + 10 * Math.max(0.0, album) + 12 * duration;
        // Strong title plus artist and tight duration can rescue fuzzy but correct aliases and short typos.
        if (title >= .64 && artist >= .94 && duration >= .80 && albumMatches) {
            titleMatches = true;
        }
        // No artist does not mean an artist match, but exact title, very close timing and the same album can corroborate.
        boolean albumRescue = !knowsArtist && title >= .96 && album >= .90 && duration >= .88;
        boolean hasRecordingEvidence = artistMatches || albumRescue;
        String reason;
        Confidence confidence;
        if (!conflict.isEmpty()) {
            identity = 0;
            titleMatches = false;
            reason = "version-" + conflict;
            confidence = Confidence.NONE;
        } else if (!titleMatches || (hasDuration && gap > maxGap) || (knowsArtist && artist < .46)) {
            identity = Math.min(identity, MIN_ACCEPT_SCORE - 1);
            reason = !titleMatches ? "title" : (hasDuration && gap > maxGap ? "duration-gap" : "artist-conflict");
            confidence = Confidence.NONE;
        } else if (!hasRecordingEvidence || identity < MIN_ACCEPT_SCORE - .49) {
            identity = Math.min(identity, MIN_ACCEPT_SCORE - 1);
            reason = !hasRecordingEvidence ? "insufficient-identity" : "weak-corroboration";
            confidence = Confidence.LOW;
        } else if (title >= .93 && artist >= .88 && duration >= .81 && identity >= 86) {
            reason = "title+artist+duration";
            confidence = Confidence.HIGH;
        } else {
            reason = albumRescue ? "title+album+duration" : "title+artist";
            confidence = Confidence.MEDIUM;
        }
        return new Result((int) Math.round(Math.max(0.0, Math.min(100.0, identity))), titleMatches, artistMatches,
                album < 0.0 ? null : Boolean.valueOf(albumMatches), title, artist, album, duration,
                !conflict.isEmpty(), confidence, reason);
    }

    private static boolean knownAlbum(String album) {
        return !LyricMatchText.isBlank(album) && !LyricMatchText.normalize(album)
                .matches("(?iu)^(?:unknown(?:album)?|na|null|未知(?:专辑)?|无|不明)$");
    }
}
