package dev.real.structure;
public final class StructureModelTest {
    public static void main(String[] args) {
        check(StructureModel.crack(0.29)==0 && StructureModel.crack(0.30)==1 && StructureModel.crack(0.90)==3);
        check(StructureModel.damage(0, 100, 100, 5, true)==0);
        check(StructureModel.damage(0, 180, 100, 2, true)==1);
        check(StructureModel.damage(0, 20, 100, 5, false)==1);
        System.out.println("Structural damage regression checks passed.");
    }
    private static void check(boolean passed) { if (!passed) throw new AssertionError("structural model"); }
}
