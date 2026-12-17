package com.muoniumplayer.core.ncm.music.lyrics;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Classify explicit recording/edit labels before comparing song-title text. */
final class LyricVersion {
    enum Kind { STUDIO, LIVE, COVER, REMIX, INSTRUMENTAL, FAST, SLOW, SPEED, SHORT, EXTENDED,
                ACOUSTIC, DEMO, RERECORD, REMASTER, RADIO, CLEAN, EXPLICIT }

    record Title(String base, Set<Kind> kinds, String year, String rate, String variant) {
        boolean marked() { return !kinds.isEmpty(); }
    }

    private record Rule(Kind kind, Pattern phrase, Pattern end) {
        Rule(Kind kind, String text) {
            this(kind, Pattern.compile("(?<![a-z])(?:" + text + ")(?![a-z])"),
                    Pattern.compile("(?<![a-z])(?:" + text + ")(?![a-z])" +
                            "(?:\\s*(?:ver(?:sion)?\\.?|edit|mix|版|版本|バージョン|音源))?$"));
        }
    }

    private static final Rule[] RULES = {
        new Rule(Kind.STUDIO, "studio(?:\\s+(?:recording|version))?|original(?:\\s+version)?|录音室|录音棚|原版|原曲"),
        new Rule(Kind.LIVE, "live|concert\\s+(?:ver(?:sion)?|recording)|现场(?:版|录音)?|演唱会(?:版)?|ライブ(?:版|音源)?|ライヴ"),
        new Rule(Kind.COVER, "cover(?:ed\\s+by)?|翻唱|カバー|歌ってみた|弾いてみた"),
        new Rule(Kind.REMIX, "re[ -]?mix|リミックス|混音(?:版)?|再编曲"),
        new Rule(Kind.INSTRUMENTAL, "instrumental|karaoke|off[ -]?vocals?|inst\\.?|伴奏|纯音乐|没人声|カラオケ|インスト(?:ゥルメンタル)?|歌なし"),
        new Rule(Kind.FAST, "sped[ -]?up|speed[ -]?up|nightcore|加速(?:版)?|快放|倍速|スピードアップ|早回し"),
        new Rule(Kind.SLOW, "slow(?:ed|\\s+down)(?:\\s*(?:[+&]|and)\\s*reverb)?|daycore|降速(?:版)?|慢放|减速|スロー(?:ダウン)?"),
        new Rule(Kind.SPEED, "speed[ -]?(?:change|edit|version)|变速(?:版)?|異速|速度変更"),
        new Rule(Kind.SHORT, "tv[ -]?(?:size|edit|ver(?:sion)?)|short\\s+(?:ver(?:sion)?|edit)|short\\s+size|短版|短尺|电视版|テレビ(?:サイズ|版)"),
        new Rule(Kind.EXTENDED, "extended(?:\\s+mix)?|long\\s+ver(?:sion)?|加长(?:版)?|完整版|フル(?:サイズ|版)|ロング(?:版|バージョン)"),
        new Rule(Kind.ACOUSTIC, "acoustic|unplugged|不插电|木吉他(?:版)?|アコースティック"),
        new Rule(Kind.DEMO, "demo|样带|试唱|デモ"),
        new Rule(Kind.RERECORD, "re[ -]?record(?:ed|ing)?|taylor['’]s version|重录(?:版)?|再录音|再録"),
        new Rule(Kind.REMASTER, "re[ -]?master(?:ed)?|重制(?:版)?|再版|リマスター"),
        new Rule(Kind.RADIO, "radio[ -]?(?:edit|mix|ver(?:sion)?)|电台剪辑|ラジオエディット"),
        new Rule(Kind.CLEAN, "clean(?:\\s+ver(?:sion)?)?|消音版|クリーン版"),
        new Rule(Kind.EXPLICIT, "explicit(?:\\s+ver(?:sion)?)?|未消音版|无删减版|無修正版")
    };

    private static final Pattern REMIX_PREFIX = Pattern.compile("^(?:re[ -]?mix|リミックス|混音)\\s+(?:by\\s+)?(.+)$");
    private static final Pattern REMIX_SUFFIX = Pattern.compile("^(.+?)\\s+(?:re[ -]?mix|リミックス|混音)(?:\\s+(?:version|ver\\.?))?$");
    private static final Pattern GENERIC_REMIX = Pattern.compile("^(?:version|ver\\.?|edit|mix|版|版本)$");
    private static final Pattern BRACKETS = Pattern.compile("[\\[({【「『〈《〈〔]([^\\])}】」』〉》〕]{1,160})[\\])}】」』〉》〕]");
    private static final Pattern SEPARATOR = Pattern.compile("\\s+[-–—:]\\s+");
    // Unbracketed recording labels require both a cue and a venue word.
    private static final Pattern VENUE_TAIL = Pattern.compile(
            "\\s+live\\s+(?:at|from|in)\\s+.{0,68}\\b(?:theatre|theater|hall|arena|stadium|festival|studio|bowl|opera|amphitheatre|amphitheater)\\b(?:\\s+\\d{4})?$");
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])");
    private static final Pattern RATE = Pattern.compile("(?<![0-9.])([0-9](?:\\.[0-9]{1,2})?)\\s*[x×倍](?![a-z0-9])");

    private LyricVersion() {}

    static Title read(String value) {
        if (LyricMatchText.isBlank(value)) return new Title("", Set.of(), "", "", "");
        String input = Normalizer.normalize(value, Normalizer.Form.NFKC).strip();
        EnumSet<Kind> kinds = EnumSet.noneOf(Kind.class);
        List<String> markers = new ArrayList<>();
        Matcher bracket = BRACKETS.matcher(input);
        StringBuffer base = new StringBuffer();
        while (bracket.find()) {
            String part = LyricMatchText.simplified(bracket.group(1));
            if (addSegment(part, kinds)) {
                markers.add(part);
                bracket.appendReplacement(base, " ");
            }
        }
        bracket.appendTail(base);

        String text = base.toString().strip();
        int lastSplit = 0;
        Matcher separators = SEPARATOR.matcher(text);
        while (separators.find()) lastSplit = separators.end();
        while (lastSplit > 0) {
            String last = LyricMatchText.simplified(text.substring(lastSplit));
            if (!addSegment(last, kinds)) break;
            markers.add(last);
            text = text.substring(0, lastSplit).replaceFirst("\\s+[-–—:]\\s+$", "").strip();
            lastSplit = 0;
            separators = SEPARATOR.matcher(text);
            while (separators.find()) lastSplit = separators.end();
        }
        // A clear version suffix, not a word that occurs in the middle of a title such as "Live Forever".
        String simple = LyricMatchText.simplified(text);
        int tail = simple.length();
        Matcher venue = VENUE_TAIL.matcher(simple);
        if (venue.find() && venue.start() >= 4 && simple.length() == text.length()) {
            kinds.add(Kind.LIVE);
            markers.add(venue.group());
            tail = venue.start();
        }
        for (Rule rule : RULES) {
            Matcher suffix = rule.end.matcher(simple);
            while (suffix.find()) {
                int start = suffix.start();
                if (start == 0 || start >= tail || text.length() != simple.length()) continue;
                char before = simple.charAt(start - 1);
                boolean strong = rule.kind != Kind.CLEAN && rule.kind != Kind.EXPLICIT
                        && rule.kind != Kind.STUDIO && rule.kind != Kind.DEMO;
                if (strong && (Character.isWhitespace(before) || isExplicitAttachedSuffix(suffix.group()))) {
                    // Avoid stripping ordinary English phrases whose last word happens to be "live" or "cover".
                    if ((rule.kind == Kind.LIVE || rule.kind == Kind.COVER) && simple.charAt(start) < 128
                            && suffix.group().matches("live|cover")) continue;
                    kinds.add(rule.kind);
                    markers.add(suffix.group());
                    tail = start;
                }
            }
        }
        Matcher rateSuffix = RATE.matcher(simple);
        while (rateSuffix.find()) {
            int start = rateSuffix.start();
            if (start > 0 && start < tail && rateSuffix.end() == simple.length()
                    && text.length() == simple.length() && Character.isWhitespace(simple.charAt(start - 1))
                    && addSegment(rateSuffix.group(), kinds)) {
                markers.add(rateSuffix.group());
                tail = start;
            }
        }
        if (tail < text.length()) text = text.substring(0, tail).strip();
        String year = "", rate = "", variant = "";
        for (String marker : markers) {
            Matcher y = YEAR.matcher(marker);
            if (year.isEmpty() && y.find()) year = y.group();
            Matcher r = RATE.matcher(marker);
            if (rate.isEmpty() && r.find()) rate = r.group(1);
            if (variant.isEmpty()) variant = remixName(marker);
        }
        return new Title(text.isEmpty() ? input : text, Set.copyOf(kinds), year, rate, variant);
    }

    private static boolean isExplicitAttachedSuffix(String suffix) {
        return !suffix.isEmpty() && suffix.charAt(0) >= 128
                && (suffix.endsWith("版") || suffix.endsWith("版本") || suffix.endsWith("音源")
                || suffix.endsWith("バージョン") || suffix.endsWith("サイズ") || suffix.equals("歌ってみた"));
    }

    private static String remixName(String segment) {
        Matcher prefix = REMIX_PREFIX.matcher(segment);
        Matcher suffix = REMIX_SUFFIX.matcher(segment);
        String name = prefix.matches() ? prefix.group(1) : (suffix.matches() ? suffix.group(1) : "");
        return GENERIC_REMIX.matcher(name).matches() ? "" : name;
    }

    private static boolean incompatibleRemixNames(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        boolean leftLatin = a.codePoints().allMatch(c -> c <= 127);
        boolean rightLatin = b.codePoints().allMatch(c -> c <= 127);
        return leftLatin == rightLatin && LyricMatchText.similarity(a, b) < .60;
    }

    private static boolean addSegment(String segment, EnumSet<Kind> kinds) {
        boolean found = false;
        for (Rule rule : RULES) {
            if (rule.phrase.matcher(segment).find()) {
                kinds.add(rule.kind);
                found = true;
            }
        }
        Matcher r = RATE.matcher(segment);
        if (r.find()) {
            double value = Double.parseDouble(r.group(1));
            if (value != 1.0 && value > 0.0) {
                kinds.add(value > 1.0 ? Kind.FAST : Kind.SLOW);
                found = true;
            }
        }
        return found;
    }

    /** Unknown is not studio by fiat: benign labels can differ, timing-changing explicit edits cannot. */
    static String conflict(Title target, Title candidate) {
        if (opposes(target, candidate, Kind.FAST, Kind.SLOW)) return "speed-direction";
        boolean ambiguousSpeed = target.kinds.contains(Kind.SPEED) || candidate.kinds.contains(Kind.SPEED);
        if (ambiguousSpeed && !opposes(target, candidate, Kind.SPEED, Kind.FAST)
                && !opposes(target, candidate, Kind.SPEED, Kind.SLOW)
                && target.kinds.contains(Kind.SPEED) != candidate.kinds.contains(Kind.SPEED)) return "speed-direction";
        for (Kind kind : Kind.values()) {
            if (kind == Kind.SPEED || (ambiguousSpeed && (kind == Kind.FAST || kind == Kind.SLOW))) continue;
            if (kind == Kind.STUDIO || kind == Kind.REMASTER || kind == Kind.CLEAN || kind == Kind.EXPLICIT
                    || kind == Kind.EXTENDED) continue;
            if (target.kinds.contains(kind) != candidate.kinds.contains(kind)) return kind.name();
        }
        if (opposes(target, candidate, Kind.SHORT, Kind.EXTENDED)
                || opposes(target, candidate, Kind.CLEAN, Kind.EXPLICIT)) return "edit";
        if (!target.year.isEmpty() && !candidate.year.isEmpty() && !target.year.equals(candidate.year)
                && ((target.kinds.contains(Kind.LIVE) && candidate.kinds.contains(Kind.LIVE))
                || (target.kinds.contains(Kind.REMASTER) && candidate.kinds.contains(Kind.REMASTER)))) return "year";
        if (!target.rate.isEmpty() && !candidate.rate.isEmpty()
                && Math.abs(Double.parseDouble(target.rate) - Double.parseDouble(candidate.rate)) > 0.015) return "rate";
        if (incompatibleRemixNames(target.variant, candidate.variant)) return "remixer";
        return "";
    }

    private static boolean opposes(Title first, Title second, Kind a, Kind b) {
        return (first.kinds.contains(a) && second.kinds.contains(b)) || (first.kinds.contains(b) && second.kinds.contains(a));
    }
}
