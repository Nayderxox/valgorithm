package dev.valgorithm.engine.economy;

import dev.valgorithm.domain.EconomyAction;

// L7-HOOK: NASH_ECONOMY_DP
public interface OpponentEconomyPolicy {
    double expectedOpponentLoadout(int remainingRoundsInHalf, EconomyAction ourAction);
}
