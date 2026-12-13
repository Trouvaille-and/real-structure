package dev.real.structure.api;

import net.minecraft.resources.ResourceLocation;

/** Block ID, density in g/cm³ and strength in MPa. Span is the number of unsupported horizontal blocks. */
public record MaterialStructural(ResourceLocation block, double density, double compression,
                                 double tension, int span) {
    public MaterialStructural {
        if (block == null || !Double.isFinite(density) || density <= 0 || !Double.isFinite(compression)
                || compression <= 0 || !Double.isFinite(tension) || tension < 0 || span < 0 || span > 8) {
            throw new IllegalArgumentException("Invalid structural material");
        }
    }
}
