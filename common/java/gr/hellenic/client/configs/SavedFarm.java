package gr.hellenic.client.configs;

/** Immutable profile snapshot. Positions use BlockPos.asLong(), including negative coordinates. */
public record SavedFarm(String world, String name, long a, long b, Chest chest,
                        boolean serverAutoPickup, boolean smoothCamera,
                        Long resume, long sector, Long waypoint) {
    public record Chest(long block, long stand, int rows) {}
}
