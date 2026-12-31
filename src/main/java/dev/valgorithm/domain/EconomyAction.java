package dev.valgorithm.domain;

public enum EconomyAction {
    ECO(800, 0.28),
    HALF_BUY(2000, 0.39),
    FORCE_BUY(3000, 0.45),
    FULL_BUY(4300, 0.50),
    BONUS(2400, 0.42);

    private final int cost;
    private final double baseLoadoutFactor;

    EconomyAction(int cost, double baseLoadoutFactor) {
        this.cost = cost;
        this.baseLoadoutFactor = baseLoadoutFactor;
    }

    public int cost() {
        return cost;
    }

    public double baseLoadoutFactor() {
        return baseLoadoutFactor;
    }
}
