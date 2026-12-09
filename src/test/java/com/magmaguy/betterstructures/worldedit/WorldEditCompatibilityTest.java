package com.magmaguy.betterstructures.worldedit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which failures are WorldEdit's own, judged from the stack alone. */
class WorldEditCompatibilityTest {
    private static Throwable thrownFrom(Throwable failure, String... classNames) {
        StackTraceElement[] frames = new StackTraceElement[classNames.length];
        for (int index = 0; index < classNames.length; index++)
            frames[index] = new StackTraceElement(classNames[index], "method", "File.java", 1);
        failure.setStackTrace(frames);
        return failure;
    }

    @Test
    void aPasteThatFailsInWorldEditsCodeForAnotherMinecraftVersionIsWorldEdits() {
        // WorldEdit 7.4.6 on Minecraft 26.4: its 26.3 adapter calls a server method that is gone.
        Throwable failure = thrownFrom(new NoSuchMethodError("TagValueInput.create"),
                "com.sk89q.worldedit.bukkit.adapter.impl.v26_3.PaperweightAdapter",
                "com.sk89q.worldedit.bukkit.adapter.impl.v26_3.PaperweightWorldNativeAccess",
                "com.sk89q.worldedit.bukkit.BukkitWorld",
                "com.magmaguy.betterstructures.worldedit.Schematic");

        StackTraceElement origin = WorldEditCompatibility.worldEditOrigin(failure);

        assertNotNull(origin);
        assertEquals("com.sk89q.worldedit.bukkit.adapter.impl.v26_3.PaperweightAdapter", origin.getClassName());
    }

    @Test
    void aFailureInsideTheServerStillBelongsToTheAdapterThatCalledIt() {
        Throwable failure = thrownFrom(new IllegalStateException("bad block entity"),
                "net.minecraft.world.level.block.entity.BlockEntity",
                "com.fastasyncworldedit.bukkit.adapter.impl.fawe.v26_3.PaperweightFaweAdapter",
                "com.magmaguy.betterstructures.worldedit.Schematic");

        assertNotNull(WorldEditCompatibility.worldEditOrigin(failure));
    }

    @Test
    void aFailureInBetterStructuresOwnCodeIsNotWorldEdits() {
        Throwable failure = thrownFrom(new IllegalStateException("our bug"),
                "com.magmaguy.betterstructures.worldedit.Schematic",
                "com.sk89q.worldedit.bukkit.BukkitWorld");

        assertNull(WorldEditCompatibility.worldEditOrigin(failure));
    }
}
