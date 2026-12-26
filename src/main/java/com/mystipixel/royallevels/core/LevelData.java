package com.mystipixel.royallevels.core;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything RoyalLevels keeps for one player profile, packed into one eco data value.
 *
 * <p>One value, not one per track: RoyalSkyblock copies eco values between profiles, and a key per
 * track would leak progress between profiles when a track file is removed. Track values whose file is
 * gone are kept, so putting the file back restores them.
 *
 * <p>Format: {@code 1;b=<bonus>;l=<level>;p=<paid>;s=<0|1>;n=<total>;f=<off-season XP>@<ledger>;o=<old level>;c=<id>,<id>;k=<id>,<id>;t=<id>:<value>,<id>:<value>}.
 */
public final class LevelData {

    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,100}");
    private static final Pattern CHANGES = Pattern.compile("(?:^|;)c=([0-9,]+)");
    private static final Pattern PAID = Pattern.compile(";p=(\\d{1,9})(?:;|$)");

    private final Map<String, Double> values = new TreeMap<>();
    private final Set<String> seen = new TreeSet<>();
    private double bonus;
    private int level;
    private int paid;
    private boolean seeded;
    private Double total;
    private double offSeason;
    private String ledger = newLedger();
    private int oldLevel = -1;
    private final Set<Long> changes = new TreeSet<>();

    public static LevelData fresh() {
        return new LevelData();
    }

    /** The highest value reached on a track, or 0. */
    public double value(String track) {
        return values.getOrDefault(track, 0.0);
    }

    /** Raises a track's value. Lower values are ignored: the highest value reached is what counts. */
    public boolean raise(String track, double value) {
        if (!Double.isFinite(value) || value <= value(track)) {
            return false;
        }
        values.put(track, value);
        return true;
    }

    /** Sets a track's value exactly, lower included. Admin repair only. */
    public void set(String track, double value) {
        if (!Double.isFinite(value) || value <= 0) {
            values.remove(track);
        } else {
            values.put(track, value);
        }
    }

    /** Whether a read track has given a number on this profile yet (its first reading is a quiet backfill). */
    public boolean seen(String track) {
        return seen.contains(track);
    }

    public void markSeen(String track) {
        if (ID.matcher(track).matches()) {
            seen.add(track);
        }
    }

    public Map<String, Double> values() {
        return Collections.unmodifiableMap(values);
    }

    public double bonus() {
        return bonus;
    }

    public void bonus(double bonus) {
        if (Double.isFinite(bonus)) {
            this.bonus = bonus;
        }
    }

    /** The level last applied to this profile. With keep-level-on-xp-loss it never goes down. */
    public int level() {
        return level;
    }

    public void level(int level) {
        this.level = Math.max(0, level);
    }

    /** The highest level whose level-up effects ran on this profile. */
    public int paid() {
        return paid;
    }

    public void paid(int paid) {
        this.paid = Math.max(0, paid);
    }

    /** Whether the first backfill of read tracks has happened. */
    public boolean seeded() {
        return seeded;
    }

    public void seeded(boolean seeded) {
        this.seeded = seeded;
    }

    /** The total XP last worked out for this profile, or null when it was saved by a version that did not keep it. */
    public Double total() {
        return total;
    }

    public void total(double total) {
        if (Double.isFinite(total)) {
            this.total = total;
        }
    }

    /**
     * All the XP of this profile that no season may count: earned while none ran, old progress counted late, config
     * changes and admin corrections. It is saved in the same value as the XP itself, so a crash cannot separate them.
     */
    public double offSeason() {
        return offSeason;
    }

    public void addOffSeason(double xp) {
        if (Double.isFinite(xp)) {
            offSeason += xp;
        }
    }

    /**
     * Names the count in {@link #offSeason}. A new one begins with a new profile, a reset, or a value saved by a
     * version that did not keep it, and the database then does not compare it with the count it knew before.
     */
    public String ledger() {
        return ledger;
    }

    /**
     * The level this had when it was first read after an update from a version without a {@link #ledger}, or -1. It is
     * saved too, until {@link #oldLevelNoted}, because it is the only way to tell which line in the database is its own.
     */
    public int oldLevel() {
        return oldLevel;
    }

    /** The database has the ledger now. */
    public void oldLevelNoted() {
        oldLevel = -1;
    }

    private static String newLedger() {
        return Long.toHexString(ThreadLocalRandom.current().nextLong());
    }

    /** Ids of the changes staff made while the player was offline that this value already has in it. */
    public Set<Long> changes() {
        return Collections.unmodifiableSet(changes);
    }

    public void changes(Collection<Long> ids) {
        Set<Long> copy = Set.copyOf(ids);
        changes.clear();
        changes.addAll(copy);
    }

    public void addChange(long id) {
        changes.add(id);
    }

    /**
     * The paid record out of a value that {@link #decode} refuses, or 0. A profile that is reset because its
     * value is damaged keeps it, so its level-up effects do not run a second time.
     */
    public static int salvagePaid(String raw) {
        Matcher matcher = PAID.matcher(raw == null ? "" : raw);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /** The changes a value that {@link #decode} refuses already had in it, as far as they can be read. */
    public static Set<Long> salvageChanges(String raw) {
        Set<Long> out = new TreeSet<>();
        Matcher matcher = CHANGES.matcher(raw == null ? "" : raw);
        if (matcher.find()) {
            for (String id : matcher.group(1).split(",")) {
                if (!id.isEmpty() && id.length() < 20) {
                    try {
                        out.add(Long.parseLong(id));
                    } catch (NumberFormatException ignored) {
                        // damaged as well
                    }
                }
            }
        }
        return out;
    }

    public String encode() {
        StringBuilder out = new StringBuilder("1");
        out.append(";b=").append(bonus);
        out.append(";l=").append(level);
        out.append(";p=").append(paid);
        out.append(";s=").append(seeded ? 1 : 0);
        if (total != null) {
            out.append(";n=").append(total);
        }
        out.append(";f=").append(offSeason).append('@').append(ledger);
        if (oldLevel >= 0) {
            out.append(";o=").append(oldLevel);
        }
        if (!changes.isEmpty()) {
            out.append(";c=");
            boolean firstId = true;
            for (long id : changes) {
                out.append(firstId ? "" : ",").append(id);
                firstId = false;
            }
        }
        out.append(";k=").append(String.join(",", seen));
        out.append(";t=");
        boolean first = true;
        for (Map.Entry<String, Double> entry : values.entrySet()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            out.append(entry.getKey()).append(':').append(entry.getValue());
        }
        return out.toString();
    }

    /**
     * Reads a packed value. Empty or missing is a fresh profile. Returns null for a value that cannot
     * be read, which the caller must treat as "do not overwrite", never as "start over".
     */
    public static LevelData decode(String raw) {
        LevelData data = new LevelData();
        if (raw == null || raw.isBlank()) {
            return data;
        }
        String[] parts = raw.split(";", -1);
        if (!parts[0].equals("1")) {
            return null;
        }
        boolean ledgerSaved = false;
        try {
            for (int i = 1; i < parts.length; i++) {
                String part = parts[i];
                int eq = part.indexOf('=');
                if (eq < 1) {
                    return null;
                }
                String key = part.substring(0, eq);
                String value = part.substring(eq + 1);
                switch (key) {
                    case "b" -> data.bonus(Double.parseDouble(value));
                    case "l" -> data.level(Integer.parseInt(value));
                    case "p" -> data.paid(Integer.parseInt(value));
                    case "n" -> data.total(Double.parseDouble(value));
                    case "f" -> {
                        int at = value.indexOf('@');
                        if (at < 1) {
                            return null;
                        }
                        data.addOffSeason(Double.parseDouble(value.substring(0, at)));
                        data.ledger = value.substring(at + 1);
                        ledgerSaved = true;
                    }
                    case "c" -> {
                        for (String id : value.split(",")) {
                            data.changes.add(Long.parseLong(id));
                        }
                    }
                    case "o" -> data.oldLevel = Integer.parseInt(value);
                    case "s" -> data.seeded(value.equals("1"));
                    case "k" -> {
                        if (value.isEmpty()) {
                            break;
                        }
                        for (String id : value.split(",")) {
                            if (!ID.matcher(id).matches()) {
                                return null;
                            }
                            data.seen.add(id);
                        }
                    }
                    case "t" -> {
                        if (value.isEmpty()) {
                            break;
                        }
                        for (String pair : value.split(",")) {
                            int colon = pair.lastIndexOf(':');
                            if (colon < 1) {
                                return null;
                            }
                            String id = pair.substring(0, colon);
                            if (!ID.matcher(id).matches()) {
                                return null;
                            }
                            data.set(id, Double.parseDouble(pair.substring(colon + 1)));
                        }
                    }
                    default -> {
                        // a key from a newer version: ignored, so a downgrade still reads the rest
                    }
                }
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (!ledgerSaved) {
            data.oldLevel = data.level;
        }
        return data;
    }

    public LevelData copy() {
        LevelData copy = decode(encode());
        return copy == null ? fresh() : copy;
    }
}
