package com.magmaguy.betterstructures.worldedit;

import com.magmaguy.betterstructures.MetadataHandler;
import com.magmaguy.betterstructures.config.DefaultConfig;
import com.magmaguy.betterstructures.util.WorldEditUtils;
import com.magmaguy.magmacore.util.Logger;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockState;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.type.Bell;
import org.bukkit.block.data.type.Cocoa;
import org.bukkit.block.data.type.CoralWallFan;
import org.bukkit.block.data.type.HangingSign;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.block.data.type.PointedDripstone;
import org.bukkit.block.data.type.TripwireHook;
import org.bukkit.block.data.type.WallHangingSign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;

public class Schematic {
    // Queue to hold pending paste operations
    private static final Queue<PasteOperation> pasteQueue = new ConcurrentLinkedQueue<>();
    private static boolean erroredOnce = false;
    private static boolean isDistributedPasting = false;
    private static BukkitTask activePasteTask = null;
    private static PasteOperation activePasteOperation = null;

    // Paste operations run on the server thread. Classify each destination material once.
    private static final Map<Material, Boolean> BLOCK_ENTITY_MATERIALS = new EnumMap<>(Material.class);

    private Schematic() {
    }

    /**
     * Loads a schematic from a copy of the installed file.
     *
     * @param schematicFile The file to read
     * @param source        The installed schematic it was copied from, named in error messages
     * @return The loaded clipboard or null if loading failed
     */
    public static Clipboard load(File schematicFile, File source) {
        Clipboard clipboard;

        ClipboardFormat format = ClipboardFormats.findByFile(schematicFile);
        if (format == null) {
            Logger.warn("Failed to load schematic " + source.getPath() + ": WorldEdit does not recognize its format.");
            return null;
        }

        try (FileInputStream input = new FileInputStream(schematicFile);
             ClipboardReader reader = format.getReader(input)) {
            clipboard = reader.read();
        } catch (IOException e) {
            Logger.warn("Failed to read schematic " + source.getPath() + ": " + e.getMessage());
            e.printStackTrace();
            return null;
        } catch (Exception | LinkageError e) {
            if (WorldEditCompatibility.report(e, source)) return null;
            Logger.warn("Failed to load schematic " + source.getPath() + " (" + e + "). If the file is not damaged, check that your WorldEdit build supports this server version.");
            boolean firstFailure = !erroredOnce;
            erroredOnce = true;
            if (firstFailure) e.printStackTrace();
            else Logger.warn("Hiding stacktrace for this error, as it has already been printed once");
            return null;
        }
        return clipboard;
    }

    /**
     * Pastes a schematic synchronously
     *
     * @param clipboard The WorldEdit clipboard containing the schematic
     * @param location  The location to paste at
     */
    public static void paste(Clipboard clipboard, Location location) {
        World world = BukkitAdapter.adapt(location.getWorld());
        try (EditSession editSession = WorldEdit.getInstance().newEditSession(world)) {
            Operation operation = new ClipboardHolder(clipboard)
                    .createPaste(editSession)
                    .to(BlockVector3.at(location.getX(), location.getY(), location.getZ()))
                    // configure here
                    .build();
            Operations.complete(operation);
        } catch (WorldEditException e) {
            throw new RuntimeException(e);
        }
    }

    private static boolean isSolidBlock(Clipboard schematicClipboard, Map<BlockState, PreparedState> states,
                                        BlockVector3 clipboardPosition) {
        return states.computeIfAbsent(schematicClipboard.getBlock(clipboardPosition), PreparedState::new).solid();
    }

    /**
     * One clipboard state, adapted once per paste. A paste reads every position of its clipboard, but a
     * clipboard holds a few hundred states; adapting each position again parsed its block id two or three
     * times and its whole state string once. Pasting only reads the block data, so positions share it.
     */
    private static final class PreparedState {
        private final BlockState state;
        private final Material material;
        private final boolean air;
        private Boolean solid;
        private BlockData blockData;
        private boolean blockDataParsed;

        private PreparedState(BlockState state) {
            this.state = state;
            material = WorldEditUtils.adaptMaterial(state);
            air = WorldEditUtils.isAir(state);
        }

        private boolean solid() {
            if (solid == null) solid = WorldEditUtils.isSolid(state);
            return solid;
        }

        private BlockData blockData() {
            if (!blockDataParsed) {
                blockData = material == null ? null : WorldEditUtils.createBlockDataOrNull(state);
                blockDataParsed = true;
            }
            return blockData;
        }

        private boolean hangsOnNeighbor() {
            if (hangs == null) {
                BlockData data = blockData();
                hangs = data != null && Schematic.hangsOnNeighbor(data);
            }
            return hangs;
        }

        private Boolean hangs;
    }

    /**
     * Whether a block hangs on a neighbour beside or above it: a wall sign, ladder, hanging lantern, wall button.
     * A paste fills each column from the bottom, one column after another, so such a support is often placed
     * after the block it holds. Until then the block hangs on whatever the terrain has there, and a terrain block
     * that gives way meanwhile (a snow layer losing the ground under it) pops it off. These blocks are pasted
     * last instead, once every support is in place. A block that stands on the one below is already safe.
     */
    static boolean hangsOnNeighbor(BlockData data) {
        if (data instanceof Lantern lantern) return lantern.isHanging();
        if (data instanceof FaceAttachable attachable)
            return attachable.getAttachedFace() != FaceAttachable.AttachedFace.FLOOR;
        if (data instanceof Bell bell) return bell.getAttachment() != Bell.Attachment.FLOOR;
        if (data instanceof PointedDripstone dripstone) return dripstone.getVerticalDirection() == BlockFace.DOWN;
        if (data instanceof WallSign || data instanceof HangingSign || data instanceof WallHangingSign
                || data instanceof Ladder || data instanceof TripwireHook || data instanceof CoralWallFan
                || data instanceof Cocoa) return true;
        String name = data.getMaterial().name();
        return name.endsWith("_WALL_BANNER") || name.endsWith("WALL_TORCH")
                || name.equals("VINE") || name.equals("GLOW_LICHEN");
    }

    /**
     * Block-entity data (sign text, container contents, banner patterns, lectern books) only pastes through
     * WorldEdit, and each block pasted that way opens its own edit session. Every other block is whole in its
     * block data. End gateways keep only their block data: their saved exit points into the world the build
     * was made in.
     */
    static boolean pastesThroughWorldEdit(BaseBlock baseBlock, Material material) {
        return baseBlock.getNbtReference() != null && material != Material.END_GATEWAY;
    }

    private static void pasteClipboardBlock(
            Clipboard schematicClipboard,
            Location adjustedLocation,
            Function<Boolean, Material> pedestalMaterialProvider,
            Map<BlockState, PreparedState> states,
            BlockVector3 min,
            PasteCoordinate coordinate,
            List<PasteCoordinate> hangingBlocks) {
        int x = coordinate.x();
        int y = coordinate.y();
        int z = coordinate.z();
        BlockVector3 adjustedClipboardLocation = BlockVector3.at(
                x + min.x(),
                y + min.y(),
                z + min.z());
        BaseBlock baseBlock = schematicClipboard.getFullBlock(adjustedClipboardLocation);
        BlockState blockState = baseBlock.toImmutableState();
        PreparedState prepared = states.computeIfAbsent(blockState, PreparedState::new);
        Material material = prepared.material;
        //The block Location#getBlock finds after adjustedLocation.clone().add(x, y, z): same sums, no copies
        Block worldBlock = adjustedLocation.getWorld().getBlockAt(
                Location.locToBlock(adjustedLocation.getX() + x),
                Location.locToBlock(adjustedLocation.getY() + y),
                Location.locToBlock(adjustedLocation.getZ() + z));

        if (material == Material.BARRIER) {
            // Special behavior: do not replace barriers.
            return;
        }
        if (prepared.air && worldBlock.getType().isAir()) {
            // Large schematics contain mostly empty volume. Avoid creating and
            // queuing an AIR BlockData object when the destination is already
            // air; interior air still carves existing terrain below.
            return;
        }
        if (hangingBlocks != null && prepared.hangsOnNeighbor()) {
            // Pasted after every other block of the clipboard, when its support is there.
            hangingBlocks.add(coordinate);
            return;
        }

        BlockData blockData = prepared.blockData();
        if (blockData == null) {
            if (prepared.air) {
                pasteBlock(new PasteBlock(worldBlock, Material.AIR.createBlockData(), null));
            } else {
                pasteBlock(new PasteBlock(worldBlock, null,
                        WorldEditUtils.createSingleBlockClipboard(baseBlock, blockState)));
            }
            return;
        }

        if (pastesThroughWorldEdit(baseBlock, material)) {
            pasteBlock(new PasteBlock(worldBlock, null,
                    WorldEditUtils.createSingleBlockClipboard(baseBlock, blockState)));
        } else if (material == Material.BEDROCK) {
            if (!worldBlock.getType().isSolid()) {
                boolean isGround = !isSolidBlock(schematicClipboard, states, BlockVector3.at(
                        adjustedClipboardLocation.x(),
                        adjustedClipboardLocation.y() + 1,
                        adjustedClipboardLocation.z()));
                Material pedestalMaterial = pedestalMaterialProvider.apply(isGround);
                pasteBlock(new PasteBlock(worldBlock, pedestalMaterial.createBlockData(), null));
            }
        } else {
            pasteBlock(new PasteBlock(worldBlock, blockData, null));
        }
    }

    /**
     * Pastes a schematic using the provided pedestal material provider
     *
     * @param schematicClipboard The clipboard containing the schematic
     * @param location The location to paste at
     * @param schematicOffset The offset of the schematic
     * @param pedestalMaterialProvider Function that provides pedestal material based on whether it's a surface block
     * @param onComplete Callback to run when paste is complete
     */
    public static void pasteSchematic(
            Clipboard schematicClipboard,
            Location location,
            Vector schematicOffset,
            Function<Boolean, Material> pedestalMaterialProvider,
            Runnable onComplete) {
        pasteQueue.add(new ClipboardPasteOperation(
                schematicClipboard,
                location.clone().add(schematicOffset),
                pedestalMaterialProvider,
                onComplete));
        startQueueIfIdle();
    }

    private static void startQueueIfIdle() {
        if (!isDistributedPasting) processNextPaste();
    }

    public static void enqueue(PasteOperation operation) {
        pasteQueue.add(operation);
        startQueueIfIdle();
    }

    /**
     * Processes the next paste operation in the queue
     */
    private static void processNextPaste() {
        long maxNanosPerTick = maxNanosPerTick(DefaultConfig.getPercentageOfTickUsedForPasting());

        RuntimeException firstFailure = null;
        int abandoned = 0;
        while (true) {
            activePasteOperation = pasteQueue.poll();
            if (activePasteOperation == null) {
                isDistributedPasting = false;
                activePasteTask = null;
                break;
            }

            isDistributedPasting = true;
            try {
                activePasteTask = new BukkitRunnable() {
                    private boolean started;

                    @Override
                    public void run() {
                        PasteOperation operation = activePasteOperation;
                        if (operation == null) {
                            cancel();
                            return;
                        }

                        try {
                            long stopTime = System.nanoTime() + maxNanosPerTick;
                            boolean processedAtLeastOne = false;
                            while (operation.hasNext() &&
                                    (!processedAtLeastOne || System.nanoTime() < stopTime)) {
                                if (!operation.ready()) break;
                                operation.pasteNext();
                                processedAtLeastOne = true;
                                started = true;
                            }

                            if (!operation.hasNext()) {
                                completeActivePaste(operation);
                                cancel();
                                processNextPaste();
                            }
                        } catch (PasteChunkReadiness.LoadTimeout timeout) {
                            // Expected where Paper strands a chunk: a console line, no stack trace.
                            Logger.warn((started ? "Stopped " + operation.label() + " partway" : "Skipped " + operation.label())
                                    + " because " + timeout.getMessage() + ". Paper can leave a chunk stuck partway"
                                    + " through generation (PaperMC/Paper#11174); BetterStructures gives up on it"
                                    + " instead of waiting on the server thread.");
                            abortActivePaste();
                            cancel();
                            processNextPaste();
                        } catch (Throwable throwable) {
                            // A WorldEdit build for another Minecraft version gets its own console box, once.
                            if (!WorldEditCompatibility.reportPaste(throwable, operation.label())) {
                                Logger.warn("Failed while pasting a BetterStructures schematic: " + throwable.getMessage());
                                throwable.printStackTrace();
                            }
                            abortActivePaste();
                            cancel();
                            processNextPaste();
                        }
                    }
                }.runTaskTimer(MetadataHandler.PLUGIN, 0L, 1L);
                break;
            } catch (RuntimeException exception) {
                abortActivePaste();
                if (firstFailure == null) firstFailure = exception;
                abandoned++;
            }
        }

        if (firstFailure != null) {
            Logger.warn("Abandoned " + abandoned
                    + " queued BetterStructures paste(s) because their paste task could not be scheduled.");
            throw firstFailure;
        }
    }

    /** Converts the configured tick share to a bounded per-tick work budget. */
    static long maxNanosPerTick(double percentage) {
        return PasteBudget.nanosPerTick(percentage);
    }

    private static void pasteBlock(PasteBlock pasteBlock) {
        if (pasteBlock.blockData() != null) {
            Block destination = pasteBlock.block();
            if (BLOCK_ENTITY_MATERIALS.computeIfAbsent(destination.getType(),
                    material -> material.createBlockData().createBlockState() instanceof TileState)) {
                // Materialize pending saved NBT before changing its block type. Otherwise
                // Paper can try to load the old block entity against the replacement state.
                destination.getState();
            }
            destination.setBlockData(pasteBlock.blockData());
        } else if (pasteBlock.clipboard() != null) {
            try (EditSession editSession = WorldEdit.getInstance().newEditSession(
                    BukkitAdapter.adapt(pasteBlock.block().getLocation().getWorld()))) {
                Operation worldeditPaste = new ClipboardHolder(pasteBlock.clipboard())
                        .createPaste(editSession)
                        .to(BlockVector3.at(
                                pasteBlock.block().getX(),
                                pasteBlock.block().getY(),
                                pasteBlock.block().getZ()))
                        .build();
                Operations.complete(worldeditPaste);
            } catch (WorldEditException e) {
                throw new RuntimeException(e);
            }
        }
    }

    private static void completeActivePaste(PasteOperation operation) {
        activePasteOperation = null;
        activePasteTask = null;
        try {
            operation.close();
            operation.onComplete();
        } catch (Throwable throwable) {
            Logger.warn("A BetterStructures paste completion callback failed: " + throwable.getMessage());
            throwable.printStackTrace();
        }
    }

    private static void abortActivePaste() {
        if (activePasteOperation != null) activePasteOperation.close();
        activePasteOperation = null;
        activePasteTask = null;
    }

    /**
     * Cancels every active and queued paste. This is required during reloads:
     * Bukkit cancels the task, but it cannot clear this class' static cursor and
     * queue by itself.
     */
    public static void shutdown() {
        for (PasteOperation operation : pasteQueue) operation.close();
        pasteQueue.clear();
        if (activePasteTask != null) {
            activePasteTask.cancel();
        }
        activePasteTask = null;
        abortActivePaste();
        isDistributedPasting = false;
    }

    public interface PasteOperation {
        boolean hasNext();

        default boolean ready() { return true; }

        default void close() { }

        /** What this operation is, for the console line when it gives up waiting for a chunk. */
        default String label() { return "a paste"; }

        void pasteNext();

        void onComplete();
    }

    private static final class ClipboardPasteOperation implements PasteOperation {
        private final Clipboard clipboard;
        private final Location adjustedLocation;
        private final Function<Boolean, Material> pedestalMaterialProvider;
        private final PasteCursor cursor;
        private final PasteChunkReadiness chunks;
        // Bounded by the clipboard's distinct states; lives only as long as this paste.
        private final Map<BlockState, PreparedState> states = new HashMap<>();
        // Blocks that hang on a neighbour, pasted after the cursor's pass; see hangsOnNeighbor.
        private final List<PasteCoordinate> hangingBlocks = new ArrayList<>();
        private int hangingPasted;
        private final Runnable onComplete;
        private final BlockVector3 minimum;
        private boolean surveyed;

        private ClipboardPasteOperation(
                Clipboard clipboard,
                Location adjustedLocation,
                Function<Boolean, Material> pedestalMaterialProvider,
                Runnable onComplete) {
            this.clipboard = clipboard;
            this.adjustedLocation = adjustedLocation;
            this.pedestalMaterialProvider = pedestalMaterialProvider;
            this.cursor = new PasteCursor(
                    clipboard.getDimensions().x(),
                    clipboard.getDimensions().y(),
                    clipboard.getDimensions().z());
            this.onComplete = onComplete;
            this.chunks = new PasteChunkReadiness(adjustedLocation.getWorld());
            //Clipboards are never modified after loading; reading the minimum once spares a region query per block
            this.minimum = clipboard.getMinimumPoint();
        }

        @Override
        public boolean ready() {
            int x = Location.locToBlock(adjustedLocation.getX()), z = Location.locToBlock(adjustedLocation.getZ());
            // Every chunk of the footprint, each with the chunks round it, before the first write: a chunk
            // that never loads then skips the whole paste instead of leaving part of a build.
            if (!surveyed) {
                if (!chunks.readyAll(x, z, x + cursor.width - 1, z + cursor.depth - 1)) return false;
                surveyed = true;
            }
            int nextX = cursor.x, nextZ = cursor.z;
            if (!cursor.hasNext()) {
                PasteCoordinate hanging = hangingBlocks.get(hangingPasted);
                nextX = hanging.x();
                nextZ = hanging.z();
            }
            return chunks.ready(Location.locToBlock(adjustedLocation.getX() + nextX),
                    Location.locToBlock(adjustedLocation.getZ() + nextZ));
        }

        @Override public String label() {
            return "the structure paste at " + adjustedLocation.getWorld().getName() + " " + adjustedLocation.getBlockX()
                    + ", " + adjustedLocation.getBlockY() + ", " + adjustedLocation.getBlockZ();
        }

        @Override public void close() {
            chunks.close();
            states.clear();
            hangingBlocks.clear();
        }

        @Override
        public boolean hasNext() {
            return cursor.hasNext() || hangingPasted < hangingBlocks.size();
        }

        @Override
        public void pasteNext() {
            if (cursor.hasNext())
                pasteClipboardBlock(clipboard, adjustedLocation, pedestalMaterialProvider, states, minimum, cursor.next(),
                        hangingBlocks);
            else
                pasteClipboardBlock(clipboard, adjustedLocation, pedestalMaterialProvider, states, minimum,
                        hangingBlocks.get(hangingPasted++), null);
        }

        @Override
        public void onComplete() {
            if (onComplete != null) onComplete.run();
        }
    }

    private static final class PasteCursor implements Iterator<PasteCoordinate> {
        private final int width;
        private final int height;
        private final int depth;
        private int x;
        private int y;
        private int z;
        private boolean hasNext;

        PasteCursor(int width, int height, int depth) {
            if (width < 0 || height < 0 || depth < 0) {
                throw new IllegalArgumentException("Paste dimensions cannot be negative");
            }
            this.width = width;
            this.height = height;
            this.depth = depth;
            this.hasNext = width > 0 && height > 0 && depth > 0;
        }

        @Override
        public boolean hasNext() {
            return hasNext;
        }

        @Override
        public PasteCoordinate next() {
            if (!hasNext) throw new NoSuchElementException("Paste cursor is exhausted");

            PasteCoordinate coordinate = new PasteCoordinate(x, y, z);
            z++;
            if (z == depth) {
                z = 0;
                y++;
                if (y == height) {
                    y = 0;
                    x++;
                    if (x == width) hasNext = false;
                }
            }
            return coordinate;
        }
    }

    private record PasteCoordinate(int x, int y, int z) {
    }

    public record PasteBlock(Block block, BlockData blockData, Clipboard clipboard) {
    }
}
