package dev.timca.customenchants.util;

import org.bukkit.Material;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the one tree a cut log belongs to. Pure coordinate logic over a
 * {@link BlockSource}, so it behaves identically in a unit test and on a server.
 *
 * <p>The logs are collected in two steps:
 * <ol>
 *   <li><b>Core</b> — logs of the very same block connected to the cut one
 *       face-to-face plus diagonally upward (that is how vanilla branches
 *       grow), in every direction: the whole tree falls wherever you cut it —
 *       at the base, halfway up the trunk or on a branch — down to the last
 *       log standing on the ground.</li>
 *   <li><b>Floating parts</b> — the same wood touching the core in any
 *       direction (corner-to-corner branches, stubs hanging in the canopy)
 *       as long as that part rests on nothing. A neighbouring tree stands on
 *       the ground, so its trunk is never swallowed.</li>
 * </ol>
 *
 * <p>Leaves go with the tree they belong to: every leaf within six leaf steps
 * of the cut logs that is nearer to them than to any log that stays. A lone
 * tree loses its whole canopy, the way vanilla leaf decay would take it. Two
 * trees with grown-together canopies are split down the middle between their
 * trunks — the felled one leaves no overhang of leaves on its neighbour, and
 * the neighbour loses none of its own. Player-placed leaves are never touched.
 *
 * <p>Nether fungi are felled the same way. Their stem is a straight column and
 * their cap is no canopy of leaves but wart blocks and shroomlights scattered
 * loosely in the air, so the cap is taken by distance: every such block near
 * the cut stems that is nearer to them than to any stem of the same kind
 * that stays.
 */
public final class TreeDetector {

    /** Vanilla leaf decay range: a leaf survives while a log is this many leaf steps away. */
    public static final int LEAF_RANGE = 6;

    private static final int[][] FACE = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    // Block kinds inside the leaf search box
    private static final byte OTHER = 0;
    private static final byte KEPT_LOG = 1;
    private static final byte LEAF = 2;
    private static final byte CUT_LOG = 3;

    private TreeDetector() {
    }

    /** Read-only view of the blocks around a cut. */
    public interface BlockSource {

        /** Block type at the coordinate; {@link Material#AIR} outside the world or in unloaded chunks. */
        Material type(int x, int y, int z);

        /**
         * True when the block can carry something: solid ground or a liquid —
         * never air, leaves, logs, plants or vines. Needs a running server;
         * tests provide their own.
         */
        default boolean supports(int x, int y, int z) {
            Material type = type(x, y, z);
            return !isAir(type) && !isLeaves(type) && !isLog(type)
                    && (type.isSolid() || type == Material.WATER || type == Material.LAVA);
        }

        /** True when the block is a leaf a player placed — those never decay and are never removed. */
        default boolean isPersistentLeaf(int x, int y, int z) {
            return false;
        }
    }

    /** A block position. */
    public record Pos(int x, int y, int z) {
    }

    /**
     * @param requireLeaves a log structure without a single leaf on its top is a build, not a tree
     * @return the logs of the tree (the cut block included), or {@code null} when the block is
     *         no fellable log, the structure is larger than {@code maxLogs} or has no leaves on top
     */
    public static List<Pos> findTree(BlockSource src, int ox, int oy, int oz,
                                     int maxLogs, boolean requireLeaves) {
        Pos origin = new Pos(ox, oy, oz);
        Material trunk = src.type(ox, oy, oz);
        if (!isFellableLog(trunk)) return null;

        List<Pos> logs = findLogs(src, origin, maxLogs);
        if (logs == null) return null;
        if (requireLeaves && !hasCrownAtTop(src, logs, trunk)) return null;
        return logs;
    }

    /**
     * The crown that falls together with the cut logs — the leaves of a tree, the
     * cap of a nether fungus.
     *
     * <p>Leaves: every leaf within {@code range} leaf steps of the cut logs that lies
     * nearer to them than to any log that stays (a tie goes to the standing tree).
     * Vanilla leaf decay alone would keep every leaf a neighbour's trunk reaches,
     * leaving the felled tree's outer leaves hanging over that neighbour; this
     * hands each leaf to its nearest tree instead. Works on the current world
     * state, so every log that actually stays — a neighbouring trunk, a protected
     * log — counts.
     *
     * <p>Fungus cap: the same rule by plain block distance, because wart blocks
     * and shroomlights do not touch each other or the stem the way leaves do.
     * Only stems of the very same wood count as rivals there — a crimson cap is
     * never claimed by a warped fungus.
     *
     * @param trunk    the wood the cut logs were made of
     * @param cutLogs  positions to treat as removed, whatever the world holds there
     */
    public static List<Pos> felledLeaves(BlockSource src, List<Pos> cutLogs, Material trunk, int range) {
        if (range <= 0 || cutLogs.isEmpty()) return List.of();
        range = Math.min(range, LEAF_RANGE);
        return isNetherTree(trunk)
                ? fungusCap(src, cutLogs, trunk, range)
                : leavesNearerToCut(src, cutLogs, range);
    }

    /** Logs a Lumberjack axe can fell a tree of — overworld logs and nether stems alike. */
    public static boolean isFellableLog(Material type) {
        String name = type.name();
        return name.endsWith("_LOG") || name.endsWith("_WOOD")
                || name.endsWith("_STEM") || name.endsWith("_HYPHAE");
    }

    /** True for the wood of a nether fungus tree: crimson or warped stems. */
    public static boolean isNetherTree(Material trunk) {
        return trunk.name().endsWith("_STEM") || trunk.name().endsWith("_HYPHAE");
    }

    /**
     * The crown of a tree of that wood: leaves for an overworld tree; for a nether
     * fungus, the wart blocks and shroomlights of its cap.
     */
    public static boolean isCrown(Material type, Material trunk) {
        if (!isNetherTree(trunk)) return isLeaves(type);
        if (type == Material.SHROOMLIGHT) return true;
        return trunk.name().startsWith("CRIMSON_")
                ? type == Material.NETHER_WART_BLOCK
                : type == Material.WARPED_WART_BLOCK;
    }

    /** Any block that keeps a leaf from being cut: a log, or the stem of a nether fungus. */
    public static boolean isLog(Material type) {
        return isFellableLog(type);
    }

    public static boolean isLeaves(Material type) {
        return type.name().endsWith("_LEAVES");
    }

    /** Name-based on purpose: {@link Material#isAir()} needs a running server. */
    private static boolean isAir(Material type) {
        return type == Material.AIR || type.name().endsWith("_AIR");
    }

    /** The core plus the floating parts of the same wood; {@code null} when bigger than {@code maxLogs}. */
    private static List<Pos> findLogs(BlockSource src, Pos origin, int maxLogs) {
        Material kind = src.type(origin.x(), origin.y(), origin.z());
        Set<Pos> inTree = new HashSet<>();
        List<Pos> logs = new ArrayList<>();
        Deque<Pos> queue = new ArrayDeque<>();
        inTree.add(origin);
        logs.add(origin);
        queue.add(origin);

        // 1. Core
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        // Diagonals only while going up, and never onto a log that is the
                        // top of another column or rests on solid ground: branches hang
                        // free (air, leaves, a vine beneath is fine), while a neighbouring
                        // trunk touching ours at a corner goes on below and a log resting
                        // on a block is part of a build.
                        if (dx != 0 && dz != 0 && dy != 1) continue;
                        Pos n = new Pos(p.x() + dx, p.y() + dy, p.z() + dz);
                        if (inTree.contains(n)) continue;
                        if (src.type(n.x(), n.y(), n.z()) != kind) continue;
                        if (dy == 1 && (dx != 0 || dz != 0)) {
                            if (src.type(n.x(), n.y() - 1, n.z()) == kind || restsOnSomething(src, n)) continue;
                        }
                        if (logs.size() >= maxLogs) return null;
                        inTree.add(n);
                        logs.add(n);
                        queue.add(n);
                    }
                }
            }
        }

        // 2. Floating parts of the same wood
        Set<Pos> foreign = new HashSet<>();
        for (int i = 0; i < logs.size(); i++) {
            Pos p = logs.get(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Pos n = new Pos(p.x() + dx, p.y() + dy, p.z() + dz);
                        if (inTree.contains(n) || foreign.contains(n)) continue;
                        if (src.type(n.x(), n.y(), n.z()) != kind) continue;
                        List<Pos> part = floatingPart(src, n, kind, inTree, maxLogs - logs.size());
                        if (part == null) {
                            foreign.add(n);
                            continue;
                        }
                        inTree.addAll(part);
                        logs.addAll(part);
                    }
                }
            }
        }
        return logs;
    }

    /**
     * The same-wood cluster around {@code start}, reachable in any direction and not
     * already part of the tree. {@code null} when the cluster rests on anything
     * (a trunk on the ground) or is larger than {@code limit}.
     */
    private static List<Pos> floatingPart(BlockSource src, Pos start, Material kind,
                                          Set<Pos> inTree, int limit) {
        Set<Pos> seen = new HashSet<>();
        List<Pos> part = new ArrayList<>();
        Deque<Pos> queue = new ArrayDeque<>();
        seen.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            if (restsOnSomething(src, p)) return null;
            part.add(p);
            if (part.size() > limit) return null;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Pos n = new Pos(p.x() + dx, p.y() + dy, p.z() + dz);
                        if (inTree.contains(n) || !seen.add(n)) continue;
                        if (src.type(n.x(), n.y(), n.z()) != kind) continue;
                        queue.add(n);
                    }
                }
            }
        }
        return part;
    }

    /** True when solid ground (or a liquid) sits right under the log. */
    private static boolean restsOnSomething(BlockSource src, Pos log) {
        return src.supports(log.x(), log.y() - 1, log.z());
    }

    /** A real tree has at least one block of its crown right next to its top-most log. */
    private static boolean hasCrownAtTop(BlockSource src, List<Pos> logs, Material trunk) {
        int top = Integer.MIN_VALUE;
        for (Pos p : logs) top = Math.max(top, p.y());
        for (Pos p : logs) {
            if (p.y() != top) continue;
            for (int[] f : FACE) {
                if (isCrown(src.type(p.x() + f[0], p.y() + f[1], p.z() + f[2]), trunk)) return true;
            }
        }
        return false;
    }

    /**
     * Block kinds of a box. The cut logs are marked gone whatever the world
     * holds there (the broken block is still in the world during the event).
     */
    private static final class Grid {
        final int minX;
        final int minY;
        final int minZ;
        final int sx;
        final int sy;
        final int sz;
        final int yz;
        final byte[] kind;

        Grid(BlockSource src, int[] box, List<Pos> cutLogs) {
            minX = box[0];
            minY = box[1];
            minZ = box[2];
            sx = box[3] - minX + 1;
            sy = box[4] - minY + 1;
            sz = box[5] - minZ + 1;
            yz = sy * sz;
            kind = new byte[sx * yz];
            int i = 0;
            for (int x = minX; x <= box[3]; x++) {
                for (int y = minY; y <= box[4]; y++) {
                    for (int z = minZ; z <= box[5]; z++) {
                        Material type = src.type(x, y, z);
                        kind[i++] = isLog(type) ? KEPT_LOG : isLeaves(type) ? LEAF : OTHER;
                    }
                }
            }
            for (Pos p : cutLogs) {
                if (inside(p)) kind[at(p)] = CUT_LOG;
            }
        }

        boolean inside(Pos p) {
            return p.x() >= minX && p.x() < minX + sx
                    && p.y() >= minY && p.y() < minY + sy
                    && p.z() >= minZ && p.z() < minZ + sz;
        }

        int at(Pos p) {
            return (p.x() - minX) * yz + (p.y() - minY) * sz + (p.z() - minZ);
        }
    }

    /** The smallest box around the logs, grown by {@code pad} on every side. */
    private static int[] box(List<Pos> logs, int pad) {
        int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
                Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Pos p : logs) {
            box[0] = Math.min(box[0], p.x());
            box[1] = Math.min(box[1], p.y());
            box[2] = Math.min(box[2], p.z());
            box[3] = Math.max(box[3], p.x());
            box[4] = Math.max(box[4], p.y());
            box[5] = Math.max(box[5], p.z());
        }
        for (int i = 0; i < 3; i++) {
            box[i] -= pad;
            box[i + 3] += pad;
        }
        return box;
    }

    /**
     * Breadth-first walk over leaves from every {@code source} cell of the grid,
     * up to {@code range} steps. Leaves conduct the walk, other blocks stop it.
     *
     * @return the distance of every leaf reached, {@code -1} elsewhere
     */
    private static byte[] walk(Grid g, byte source, int range) {
        byte[] dist = new byte[g.kind.length];
        Arrays.fill(dist, (byte) -1);
        int[] queue = new int[g.kind.length];
        int count = 0;
        for (int at = 0; at < g.kind.length; at++) {
            if (g.kind[at] == source) {
                dist[at] = 0;
                queue[count++] = at;
            }
        }
        for (int head = 0; head < count; head++) {
            int at = queue[head];
            int d = dist[at];
            if (d >= range) continue;
            int x = at / g.yz;
            int y = (at - x * g.yz) / g.sz;
            int z = at - x * g.yz - y * g.sz;
            for (int[] f : FACE) {
                int nx = x + f[0];
                int ny = y + f[1];
                int nz = z + f[2];
                if (nx < 0 || ny < 0 || nz < 0 || nx >= g.sx || ny >= g.sy || nz >= g.sz) continue;
                int n = nx * g.yz + ny * g.sz + nz;
                if (g.kind[n] != LEAF || dist[n] >= 0) continue;
                dist[n] = (byte) (d + 1);
                queue[count++] = n;
            }
        }
        return dist;
    }

    /** Manhattan distance between two blocks. */
    private static int steps(Pos a, Pos b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
    }

    /** How many blocks away the nearest of {@code logs} is. */
    private static int nearest(List<Pos> logs, Pos p) {
        int best = Integer.MAX_VALUE;
        for (Pos q : logs) best = Math.min(best, steps(p, q));
        return best;
    }

    /**
     * The cap of a felled nether fungus: every wart block and shroomlight within
     * {@code range} blocks of the cut stems that is nearer to them than to any
     * stem of the same wood that stays (a tie goes to the standing fungus).
     */
    private static List<Pos> fungusCap(BlockSource src, List<Pos> cutLogs, Material trunk, int range) {
        int[] b = box(cutLogs, range);
        Set<Pos> cut = new HashSet<>(cutLogs);
        List<Pos> kept = new ArrayList<>();
        List<Pos> cap = new ArrayList<>();
        for (int x = b[0]; x <= b[3]; x++) {
            for (int y = b[1]; y <= b[4]; y++) {
                for (int z = b[2]; z <= b[5]; z++) {
                    Material type = src.type(x, y, z);
                    if (type == trunk) {
                        Pos stem = new Pos(x, y, z);
                        if (!cut.contains(stem)) kept.add(stem);
                    } else if (isCrown(type, trunk)) {
                        Pos block = new Pos(x, y, z);
                        if (nearest(cutLogs, block) <= range) cap.add(block);
                    }
                }
            }
        }
        if (kept.isEmpty()) return cap;
        cap.removeIf(block -> nearest(kept, block) <= nearest(cutLogs, block));
        return cap;
    }

    private static List<Pos> leavesNearerToCut(BlockSource src, List<Pos> cutLogs, int range) {
        // 1. The leaves the cut logs reach
        Grid near = new Grid(src, box(cutLogs, range), cutLogs);
        byte[] fromCut = walk(near, CUT_LOG, range);
        List<Pos> candidates = new ArrayList<>();
        for (int at = 0; at < fromCut.length; at++) {
            if (fromCut[at] < 0 || near.kind[at] != LEAF) continue;
            int x = at / near.yz;
            int y = (at - x * near.yz) / near.sz;
            int z = at - x * near.yz - y * near.sz;
            Pos leaf = new Pos(near.minX + x, near.minY + y, near.minZ + z);
            if (src.isPersistentLeaf(leaf.x(), leaf.y(), leaf.z())) continue;
            candidates.add(leaf);
        }
        if (candidates.isEmpty()) return List.of();

        // 2. Nearer to the cut logs than to any log that stays. A log more than
        //    range steps away from every candidate cannot outrank the cut logs,
        //    so the box around the candidates is all that has to be read.
        Grid wide = new Grid(src, box(candidates, range), cutLogs);
        byte[] fromKept = walk(wide, KEPT_LOG, range);
        List<Pos> leaves = new ArrayList<>(candidates.size());
        for (Pos leaf : candidates) {
            int kept = fromKept[wide.at(leaf)];
            if (kept < 0 || fromCut[near.at(leaf)] < kept) leaves.add(leaf);
        }
        return leaves;
    }
}
