package com.mystipixel.royallevels.core;

/**
 * Which levels' level-up effects run now, and the paid records afterwards.
 *
 * <p>The profile keeps its own paid record; with level-up-effects-per-player the player also has one in the
 * database, shared by all their profiles. Effects are held back (nothing is marked paid) while they cannot
 * run safely: the per-player record could not be read, or level-up-effects did not load. Held-back levels
 * are paid by the next plan that can pay.
 *
 * @param firstToPay   first level to pay, or 0 when none
 * @param lastToPay    last level to pay, or 0 when none
 * @param profilePaid  the profile's paid record afterwards
 * @param playerPaid   the per-player paid record afterwards
 */
public record PayPlan(int firstToPay, int lastToPay, int profilePaid, int playerPaid) {

    /**
     * @param level       the player's level now
     * @param profilePaid the profile's paid record
     * @param playerPaid  the per-player record (only used with {@code perPlayer})
     * @param perPlayer   level-up-effects-per-player
     * @param canPay      false while effects are held back
     */
    public static PayPlan of(int level, int profilePaid, int playerPaid, boolean perPlayer, boolean canPay) {
        if (!canPay) {
            return new PayPlan(0, 0, profilePaid, playerPaid);
        }
        int mark = perPlayer ? playerPaid : profilePaid;
        int newProfile = Math.max(profilePaid, level);
        int newPlayer = perPlayer ? Math.max(playerPaid, level) : playerPaid;
        if (level <= mark) {
            return new PayPlan(0, 0, newProfile, newPlayer);
        }
        return new PayPlan(mark + 1, level, newProfile, newPlayer);
    }

    public boolean pays(int level) {
        return firstToPay > 0 && level >= firstToPay && level <= lastToPay;
    }

    public boolean paysAnything() {
        return firstToPay > 0;
    }

    /** Whether an effect with {@code every: n} runs at a level: levels n, 2n, 3n... (no every: all levels). */
    public static boolean everyMatches(Integer every, int level) {
        return every == null || every <= 1 || level % every == 0;
    }
}
