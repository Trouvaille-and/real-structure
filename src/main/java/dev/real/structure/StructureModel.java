package dev.real.structure;
final class StructureModel {
    private StructureModel() {}
    static int crack(double damage) {
        return damage >= 0.9 ? 3 : damage >= 0.6 ? 2 : damage >= 0.3 ? 1 : 0;
    }
    static double damage(double current, double load, double capacity, double seconds, boolean supported) {
        double excess = supported ? Math.max(0, load / capacity - 1) : 0.28;
        return Math.min(1, current + excess * seconds);
    }
}
