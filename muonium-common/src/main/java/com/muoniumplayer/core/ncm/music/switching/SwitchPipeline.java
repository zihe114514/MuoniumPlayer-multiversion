package com.muoniumplayer.core.ncm.music.switching;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.Candidate;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.Match;
import com.muoniumplayer.core.utils.Tuple;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.*;

/** Single coordinator owns ranking and cancellation. Workers never wait on one another. */
final class SwitchPipeline {
    record Outcome(Match match, boolean incomplete) {}
    private record Result(List<Candidate> candidates, Tuple<String, String> stream) {}
    private record Pending(Candidate candidate, long expires, MusicPlatform source) {}

    private final BlockingQueue<Future<Result>> completed = new LinkedBlockingQueue<>();
    private final Map<Future<Result>, Pending> pending = new LinkedHashMap<>();
    private final List<Candidate> ranked = new ArrayList<>();
    private final Set<String> checked = new HashSet<>();
    private final Map<Candidate, Tuple<String, String>> ready = new IdentityHashMap<>();
    private final Executor searches, checks;
    private final long searchNanos, checkNanos, totalNanos;
    private final MusicPlatform preferred;
    private int searching;
    private boolean incomplete;

    SwitchPipeline(Executor searches, Executor checks, long searchMillis, long checkMillis, long totalMillis) {
        this(searches, checks, searchMillis, checkMillis, totalMillis, null);
    }

    SwitchPipeline(Executor searches, Executor checks, long searchMillis, long checkMillis, long totalMillis,
                   MusicPlatform preferred) {
        this.preferred = preferred;
        this.searches = searches;
        this.checks = checks;
        searchNanos = TimeUnit.MILLISECONDS.toNanos(searchMillis);
        checkNanos = TimeUnit.MILLISECONDS.toNanos(checkMillis);
        totalNanos = TimeUnit.MILLISECONDS.toNanos(totalMillis);
    }

    Outcome run(List<MusicPlatform> sources, long duration, BooleanSupplier current,
                Function<MusicPlatform, List<Candidate>> search,
                Function<Music, Tuple<String, String>> check) {
        long start = System.nanoTime();
        try {
            for (MusicPlatform source : sources) {
                if (Thread.currentThread().isInterrupted() || !current.getAsBoolean()) return new Outcome(null, true);
                if (submit(searches, new Pending(null, start + searchNanos, source),
                        () -> new Result(search.apply(source), null))) searching++;
            }
            while (!Thread.currentThread().isInterrupted() && current.getAsBoolean()) {
                Future<Result> done;
                while ((done = completed.poll()) != null) collect(done, duration);
                long now = System.nanoTime();
                long remaining = totalNanos - (now - start);
                for (var iter = pending.entrySet().iterator(); iter.hasNext();) {
                    var entry = iter.next();
                    Pending job = entry.getValue();
                    if (now - job.expires < 0 || entry.getKey().isDone()) continue;
                    if (!entry.getKey().cancel(true)) continue;
                    iter.remove();
                    if (job.candidate == null) searching--;
                    incomplete = true;
                    PlaybackPerformance.Count.SWITCH_TIMEOUT.mark();
                }
                Candidate winner = best(duration, remaining <= 0);
                if (winner != null) return new Outcome(new Match(winner.music, ready.get(winner),
                        winner.score, winner.platform.getDisplayName()), incomplete);
                if (remaining <= 0) {
                    PlaybackPerformance.Count.SWITCH_TIMEOUT.mark();
                    return new Outcome(null, true);
                }
                launchChecks(check);
                if (pending.isEmpty()) return new Outcome(null, incomplete);
                // Normally awakened immediately by a completion. Bound stale-session detection too.
                long wait = Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(40));
                for (Pending job : pending.values()) wait = Math.min(wait, job.expires - now);
                done = completed.poll(Math.max(0L, wait), TimeUnit.NANOSECONDS);
                if (done != null) collect(done, duration);
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } finally {
            for (Future<Result> task : pending.keySet()) task.cancel(true);
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.SWITCH_LOOKUP, start);
        }
        return new Outcome(null, true);
    }

    private boolean submit(Executor executor, Pending job, Callable<Result> body) {
        FutureTask<Result> task = new FutureTask<>(body) {
            @Override protected void done() { completed.offer(this); }
        };
        try {
            executor.execute(task);
            pending.put(task, job);
            return true;
        } catch (RejectedExecutionException saturated) {
            incomplete = true;
            PlaybackPerformance.Count.SWITCH_BUSY.mark();
            return false;
        }
    }

    private void collect(Future<Result> done, long duration) throws InterruptedException {
        Pending job = pending.remove(done);
        if (job == null) return;
        if (job.candidate == null) searching--;
        try {
            Result result = done.get();
            if (job.candidate == null) {
                if (result.candidates == null) { incomplete = true; return; }
                ranked.addAll(result.candidates);
                sortCandidates(ranked);
                // 稳定排序只提升首选平台的高置信版本，其余保留原评分和时长顺序。
                if (preferred != null) ranked.sort(Comparator.comparing(c -> !preferredMatch(c, duration)));
            } else if (result.stream != null) {
                ready.put(job.candidate, result.stream);
            }
        } catch (ExecutionException | CancellationException failure) {
            incomplete = true;
        }
    }

    private boolean preferredMatch(Candidate candidate, long duration) {
        return candidate.platform == preferred && isHighConfidence(candidate, duration);
    }

    private Candidate best(long duration, boolean expired) {
        // 并行验证照常进行。只等首选平台的搜索和强匹配，超时仍可交付已就绪的版本。
        if (preferred != null && !expired) {
            for (Candidate candidate : ranked) {
                if (preferredMatch(candidate, duration) && ready.containsKey(candidate)) return candidate;
            }
            for (Pending job : pending.values()) {
                if (job.source == preferred && (job.candidate == null || preferredMatch(job.candidate, duration)))
                    return null;
            }
            for (Candidate candidate : ranked) {
                if (!preferredMatch(candidate, duration)) break;
                if (checked.size() < VALIDATION_LIMIT && !checked.contains(candidate.music.getStableKey())) return null;
            }
        }
        boolean higherPending = searching != 0;
        for (Candidate candidate : ranked) {
            if (ready.containsKey(candidate)) {
                if (expired || !higherPending || isHighConfidence(candidate, duration)) return candidate;
                continue;
            }
            if (!checked.contains(candidate.music.getStableKey()) && checked.size() < VALIDATION_LIMIT)
                higherPending = true;
            for (Pending job : pending.values()) if (job.candidate == candidate) higherPending = true;
        }
        return null;
    }

    private void launchChecks(Function<Music, Tuple<String, String>> check) {
        // Before discovery completes, test only each source's best match. Reserve the
        // remaining slots for stronger results still arriving from other sources.
        EnumSet<MusicPlatform> considered = EnumSet.noneOf(MusicPlatform.class);
        for (Candidate candidate : ranked) {
            if (pending.size() - searching >= VALIDATION_PARALLELISM || checked.size() >= VALIDATION_LIMIT) break;
            if (ready.containsKey(candidate)) break;
            if (searching != 0 && !considered.add(candidate.platform)) continue;
            if (!checked.add(candidate.music.getStableKey())) continue;
            submit(checks, new Pending(candidate, System.nanoTime() + checkNanos, candidate.platform),
                    () -> new Result(null, check.apply(candidate.music)));
        }
    }
}
