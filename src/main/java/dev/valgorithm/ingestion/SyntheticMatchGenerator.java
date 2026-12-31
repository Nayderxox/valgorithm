package dev.valgorithm.ingestion;

import dev.valgorithm.domain.EconomyAction;
import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.domain.PlayerStatsRecord;
import dev.valgorithm.domain.RoundRecord;
import dev.valgorithm.domain.Side;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Deterministic seeded synthetic match generator producing realistic Valorant Competitive
 * (FT13 + win-by-2 OT) and R6 Ranked (FT4 + OT) matches with round logs and a planted
 * behavioural tilt signal (prior loss streaks depress effective win probability).
 */
public final class SyntheticMatchGenerator {

    private static final List<String> VALORANT_MAPS = List.of(
        "Ascent", "Haven", "Bind", "Split", "Lotus", "Sunset", "Pearl", "Abyss"
    );
    private static final List<String> R6_MAPS = List.of(
        "Clubhouse", "Oregon", "Consulate", "Chalet", "Border", "Bank", "Villa", "Kafe Dostoyevsky"
    );
    private static final List<String> AGENTS = List.of(
        "Jett", "Omen", "Sova", "Cypher", "Hush", "Raze"
    );

    private SyntheticMatchGenerator() {
    }

    public static List<MatchRecord> generate(
        String playerHandle,
        GameTitle game,
        int matchCount,
        long seed,
        double plantedTiltPenaltyPerLoss,
        Instant startTime
    ) {
        if (matchCount <= 0) {
            return List.of();
        }
        SplittableRandom rng = new SplittableRandom(seed);
        List<MatchRecord> matches = new ArrayList<>(matchCount);
        List<String> maps = game == GameTitle.VALORANT ? VALORANT_MAPS : R6_MAPS;

        int priorLossStreak = 0;
        double hawkesState = 0.0;
        double decaySeconds = 3.0 * 3600.0;
        int currentRp = 1500;
        double latentSkill = 0.16;

        // Realistic player-specific map pool affinities (deterministic per seed)
        double[] mapBiases = new double[maps.size()];
        for (int m = 0; m < maps.size(); m++) {
            mapBiases[m] = (rng.nextDouble() - 0.5) * 0.44;
        }

        Instant cursorTime = startTime;
        int sessionRemaining = 2 + rng.nextInt(4);

        for (int i = 0; i < matchCount; i++) {
            if (i > 0) {
                long gapSec;
                if (sessionRemaining > 0) {
                    gapSec = 2200L + rng.nextLong(900L); // 37..52 min intra-session gap
                    sessionRemaining--;
                } else {
                    gapSec = (14L + rng.nextLong(22L)) * 3600L; // 14..36 hour overnight/multi-day break
                    sessionRemaining = 2 + rng.nextInt(4);
                }
                cursorTime = cursorTime.plusSeconds(gapSec);
                hawkesState *= Math.exp(-gapSec / decaySeconds);
            }

            // Smooth random-walk drift in latent skill so ratings track form over time.
            latentSkill = clamp(latentSkill + (rng.nextDouble() - 0.5) * 0.07, -0.55, 0.75);
            int mapIdx = rng.nextInt(maps.size());
            String map = maps.get(mapIdx);
            String agent = game == GameTitle.VALORANT ? AGENTS.get(rng.nextInt(AGENTS.size())) : null;
            Instant playedAt = cursorTime;

            // Planted behavioural tilt: acute intra-session Hawkes loss excitation + mild streak overhang
            double effectiveTilt = plantedTiltPenaltyPerLoss
                * (0.75 * Math.min(4.0, hawkesState) + 0.25 * Math.min(priorLossStreak, 4));
            // Realistic SBMM matchmaking noise around current skill tier
            double oppSkill = rng.nextDouble(-0.22, 0.22);
            double roundAdvantageLogit = latentSkill + mapBiases[mapIdx] - oppSkill - effectiveTilt;

            List<RoundRecord> rounds = game == GameTitle.VALORANT
                ? simulateValorantRounds(rng, roundAdvantageLogit)
                : simulateR6Rounds(rng, roundAdvantageLogit);

            int roundsFor = 0;
            int roundsAgainst = 0;
            for (RoundRecord round : rounds) {
                if (round.won()) {
                    roundsFor++;
                } else {
                    roundsAgainst++;
                }
            }
            boolean won = roundsFor > roundsAgainst;
            boolean overtime = game == GameTitle.VALORANT
                ? (roundsFor + roundsAgainst) >= 25
                : (roundsFor + roundsAgainst) >= 8;

            int kills = Math.max(0, (int) Math.round(roundsFor * 0.95 + roundsAgainst * 0.55 + rng.nextDouble(-2.5, 3.5)));
            int deaths = Math.max(1, (int) Math.round(roundsAgainst * 0.85 + roundsFor * 0.45 + rng.nextDouble(-1.5, 2.5)));
            int assists = Math.max(0, (int) Math.round(rounds.size() * 0.22 + rng.nextDouble(-1.5, 2.5)));
            double kd = Math.round((kills * 100.0) / deaths) / 100.0;
            double hsPct = Math.round((14.0 + rng.nextDouble() * 22.0) * 10.0) / 10.0;
            Integer rpDelta = game == GameTitle.R6_SIEGE
                ? (won ? 28 + rng.nextInt(20) : -(18 + rng.nextInt(15)))
                : null;
            Integer rpAfter = null;
            if (rpDelta != null) {
                currentRp = Math.max(0, currentRp + rpDelta);
                rpAfter = currentRp;
            }
            int acs = game == GameTitle.VALORANT
                ? Math.max(80, (int) Math.round(145 + kd * 65 + rng.nextDouble(-25, 25)))
                : 0;

            String matchId = String.format("syn-%s-%d-%04d",
                game == GameTitle.VALORANT ? "val" : "r6",
                Math.abs(seed % 100_000),
                i + 1
            );
            PlayerStatsRecord stats = new PlayerStatsRecord(
                playerHandle,
                won ? MatchResult.WIN : MatchResult.LOSS,
                agent,
                won ? "MVP" : "7th",
                rpAfter,
                rpDelta,
                kills,
                deaths,
                assists,
                kd,
                game == GameTitle.VALORANT ? (kills - deaths) * 14 : null,
                game == GameTitle.VALORANT ? acs : null,
                hsPct,
                game == GameTitle.VALORANT ? Math.round((110 + kd * 85) * 100.0) / 100.0 : null,
                priorLossStreak >= 3 ? "TiltRisk" : null,
                false
            );
            matches.add(new MatchRecord(
                matchId,
                game,
                game == GameTitle.VALORANT ? MatchMode.COMPETITIVE : MatchMode.RANKED,
                map,
                playedAt,
                roundsFor,
                roundsAgainst,
                overtime,
                "synthetic_seeded",
                "seed=" + seed,
                stats,
                rounds
            ));

            if (won) {
                priorLossStreak = 0;
                hawkesState *= 0.35;
            } else {
                priorLossStreak++;
                hawkesState += 1.0;
            }
        }
        return matches;
    }

    private static List<RoundRecord> simulateValorantRounds(SplittableRandom rng, double skillLogit) {
        List<RoundRecord> rounds = new ArrayList<>(26);
        int scoreA = 0;
        int scoreB = 0;
        int credits = 800;
        int lossTier = 0;
        int roundNum = 1;

        while (!isValorantFinished(scoreA, scoreB)) {
            if (roundNum == 13) {
                credits = 800;
                lossTier = 0;
            }
            Side side = (roundNum <= 12 || (roundNum > 24 && (roundNum & 1) == 1))
                ? Side.ATTACK
                : Side.DEFENSE;
            EconomyAction buy = chooseBuy(roundNum, credits, roundNum > 24);
            EconomyAction oppBuy = rng.nextDouble() < 0.65 ? EconomyAction.FULL_BUY : EconomyAction.ECO;
            int creditsBefore = credits;
            if (roundNum <= 24) {
                credits = Math.max(0, credits - buy.cost());
            } else {
                credits = 5000;
            }

            double equipDiff = (buy.baseLoadoutFactor() - oppBuy.baseLoadoutFactor()) * 2.2;
            double sideBias = side == Side.DEFENSE ? 0.08 : -0.08;
            double pWin = sigmoid(skillLogit + equipDiff + sideBias);
            boolean won = rng.nextDouble() < pWin;
            boolean planted = side == Side.ATTACK && rng.nextDouble() < (won ? 0.72 : 0.32);

            if (won) {
                scoreA++;
                credits = Math.min(9000, credits + 3000 + (planted ? 300 : 0));
                lossTier = 0;
            } else {
                scoreB++;
                int lossBonus = 1900 + lossTier * 500;
                credits = Math.min(9000, credits + lossBonus + (planted ? 300 : 0));
                lossTier = Math.min(2, lossTier + 1);
            }

            rounds.add(new RoundRecord(
                roundNum, side, buy, oppBuy, creditsBefore, credits, lossTier, planted, won
            ));
            roundNum++;
        }
        return rounds;
    }

    private static List<RoundRecord> simulateR6Rounds(SplittableRandom rng, double skillLogit) {
        List<RoundRecord> rounds = new ArrayList<>(9);
        int scoreA = 0;
        int scoreB = 0;
        int roundNum = 1;
        while (!isR6Finished(scoreA, scoreB)) {
            Side side;
            if (roundNum <= 3) {
                side = Side.ATTACK;
            } else if (roundNum <= 6) {
                side = Side.DEFENSE;
            } else {
                side = (roundNum & 1) == 1 ? Side.ATTACK : Side.DEFENSE;
            }
            double sideBias = side == Side.DEFENSE ? 0.14 : -0.14;
            boolean won = rng.nextDouble() < sigmoid(skillLogit + sideBias);
            if (won) {
                scoreA++;
            } else {
                scoreB++;
            }
            rounds.add(new RoundRecord(
                roundNum,
                side,
                EconomyAction.FULL_BUY,
                EconomyAction.FULL_BUY,
                0,
                0,
                0,
                side == Side.ATTACK && rng.nextDouble() < 0.40,
                won
            ));
            roundNum++;
        }
        return rounds;
    }

    private static EconomyAction chooseBuy(int roundNum, int credits, boolean overtime) {
        if (overtime) {
            return EconomyAction.FULL_BUY;
        }
        if (roundNum == 1 || roundNum == 13) {
            return EconomyAction.ECO;
        }
        if (credits >= EconomyAction.FULL_BUY.cost()) {
            return EconomyAction.FULL_BUY;
        }
        if (credits >= EconomyAction.FORCE_BUY.cost()) {
            return EconomyAction.FORCE_BUY;
        }
        if (credits >= EconomyAction.HALF_BUY.cost()) {
            return EconomyAction.HALF_BUY;
        }
        return EconomyAction.ECO;
    }

    private static boolean isValorantFinished(int scoreA, int scoreB) {
        if (scoreA >= 13 && scoreA - scoreB >= 2) {
            return true;
        }
        return scoreB >= 13 && scoreB - scoreA >= 2;
    }

    private static boolean isR6Finished(int scoreA, int scoreB) {
        if (scoreA >= 4 && scoreB <= 2) {
            return true;
        }
        if (scoreB >= 4 && scoreA <= 2) {
            return true;
        }
        return scoreA >= 5 || scoreB >= 5;
    }

    private static double sigmoid(double x) {
        return 1.0 / (1.0 + Math.exp(-x));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
