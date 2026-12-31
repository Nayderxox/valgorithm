package dev.valgorithm.engine.economy;

import dev.valgorithm.domain.EconomyAction;

/**
 * Strategy interface supplying expected opponent loadout quality for half-horizon economy DP.
 */
public interface OpponentEconomyPolicy {
    double expectedOpponentLoadout(int remainingRoundsInHalf, EconomyAction ourAction);
}
