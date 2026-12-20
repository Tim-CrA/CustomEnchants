package dev.timca.customenchants.util;

import dev.timca.customenchants.util.TreeDetector.BlockSource;
import dev.timca.customenchants.util.TreeDetector.Pos;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.timca.customenchants.util.TreeDetector.LEAF_RANGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class TreeDetectorTest {

    private static final Material OAK = Material.OAK_LOG;
    private static final Material OAK_LEAVES = Material.OAK_LEAVES;
    private static final Material BIRCH = Material.BIRCH_LOG;
    private static final Material BIRCH_LEAVES = Material.BIRCH_LEAVES;
    private static final Material CRIMSON = Material.CRIMSON_STEM;
    private static final Material WARPED = Material.WARPED_STEM;
    private static final Material WART = Material.NETHER_WART_BLOCK;
    private static final Material WARPED_WART = Material.WARPED_WART_BLOCK;
    private static final int MAX = 256;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** An in-memory world. */
    private static final class Fake implements BlockSource {
        final Map<Pos, Material> blocks = new HashMap<>();
        final Set<Pos> placedLeaves = new HashSet<>();

        void set(int x, int y, int z, Material type) {
            blocks.put(new Pos(x, y, z), type);
        }

        @Override
        public Material type(int x, int y, int z) {
            return blocks.getOrDefault(new Pos(x, y, z), Material.AIR);
        }

        /** Dirt and stone carry things; vines, leaves and logs do not. */
        @Override
        public boolean supports(int x, int y, int z) {
            Material type = type(x, y, z);
            return type == Material.DIRT || type == Material.STONE;
        }

        @Override
        public boolean isPersistentLeaf(int x, int y, int z) {
            return placedLeaves.contains(new Pos(x, y, z));
        }
    }

    private static Pos p(int x, int y, int z) {
        return new Pos(x, y, z);
    }

    private static Set<Pos> set(List<Pos> positions) {
        return new HashSet<>(positions);
    }

    private static Set<Pos> column(int x, int y, int z, int height) {
        Set<Pos> logs = new HashSet<>();
        for (int i = 0; i < height; i++) logs.add(p(x, y + i, z));
        return logs;
    }

    /** Puts a leaf only where nothing stands yet, so trees built later never erase earlier ones. */
    private static void leaf(Fake f, Set<Pos> canopy, int x, int y, int z, Material leaves) {
        if (f.type(x, y, z) != Material.AIR) return;
        f.set(x, y, z, leaves);
        if (canopy != null) canopy.add(p(x, y, z));
    }

    /** A blob of leaves around a branch end. */
    private static void blob(Fake f, int x, int y, int z, Material leaves) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (f.type(x + dx, y + dy, z + dz) == Material.AIR) f.set(x + dx, y + dy, z + dz, leaves);
                }
            }
        }
    }

    /**
     * Vanilla oak silhouette: a trunk on dirt under the classic three-layer canopy.
     * Returns the leaves (the trunk is placed first, so it is never in there).
     */
    private static Set<Pos> oak(Fake f, int bx, int by, int bz, int height, Material log, Material leaves) {
        Set<Pos> canopy = new HashSet<>();
        for (int y = 0; y < height; y++) f.set(bx, by + y, bz, log);
        if (f.type(bx, by - 1, bz) == Material.AIR) f.set(bx, by - 1, bz, Material.DIRT);
        for (int y = height - 3; y <= height - 2; y++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) leaf(f, canopy, bx + dx, by + y, bz + dz, leaves);
            }
        }
        for (int y = height - 1; y <= height; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (y == height && dx != 0 && dz != 0) continue; // the top layer is a plus
                    leaf(f, canopy, bx + dx, by + y, bz + dz, leaves);
                }
            }
        }
        return canopy;
    }

    /** Vanilla leaf decay written independently: a leaf rots when no log is within six leaf steps. */
    private static Map<Pos, Integer> steps(Collection<Pos> sources, Fake f) {
        Map<Pos, Integer> dist = new HashMap<>();
        Deque<Pos> queue = new ArrayDeque<>();
        for (Pos s : sources) {
            dist.put(s, 0);
            queue.add(s);
        }
        while (!queue.isEmpty()) {
            Pos q = queue.poll();
            int next = dist.get(q) + 1;
            if (next > LEAF_RANGE) continue;
            for (int[] d : FACES) {
                Pos n = p(q.x() + d[0], q.y() + d[1], q.z() + d[2]);
                if (dist.containsKey(n) || !TreeDetector.isLeaves(f.type(n.x(), n.y(), n.z()))) continue;
                dist.put(n, next);
                queue.add(n);
            }
        }
        return dist;
    }

    /** The logs still standing in the world. */
    private static List<Pos> standingLogs(Fake f) {
        List<Pos> logs = new ArrayList<>();
        for (Map.Entry<Pos, Material> e : f.blocks.entrySet()) {
            if (TreeDetector.isLog(e.getValue())) logs.add(e.getKey());
        }
        return logs;
    }

    /** Vanilla decay over the current world: the leaves no log within six leaf steps keeps. */
    private static Set<Pos> vanillaDecay(Fake f) {
        Map<Pos, Integer> dist = steps(standingLogs(f), f);
        Set<Pos> rot = new HashSet<>();
        for (Map.Entry<Pos, Material> e : f.blocks.entrySet()) {
            if (TreeDetector.isLeaves(e.getValue()) && !dist.containsKey(e.getKey())
                    && !f.placedLeaves.contains(e.getKey())) {
                rot.add(e.getKey());
            }
        }
        return rot;
    }

    /**
     * "Nearest tree" written independently: of the leaves the cut logs reach,
     * those nearer to them than to any standing log (a tie stays) go.
     */
    private static Set<Pos> nearestTree(Fake f, Collection<Pos> cutLogs) {
        Map<Pos, Integer> fromCut = steps(cutLogs, f);
        Map<Pos, Integer> fromKept = steps(standingLogs(f), f);
        Set<Pos> goes = new HashSet<>();
        for (Pos q : fromCut.keySet()) {
            if (!TreeDetector.isLeaves(f.type(q.x(), q.y(), q.z()))) continue;
            Integer cut = fromCut.get(q);
            Integer kept = fromKept.get(q);
            if ((kept == null || cut < kept) && !f.placedLeaves.contains(q)) goes.add(q);
        }
        return goes;
    }

    /** Cuts the tree at the given block: removes its logs, returns the leaves that fall with it. */
    private static List<Pos> fell(Fake f, int x, int y, int z) {
        List<Pos> logs = TreeDetector.findTree(f, x, y, z, MAX, true);
        assertNotNull(logs, "a tree is expected at " + x + "/" + y + "/" + z);
        for (Pos q : logs) f.blocks.remove(q);
        return TreeDetector.felledLeaves(f, logs, OAK, LEAF_RANGE);
    }

    private static void assertSameLeaves(Set<Pos> expected, List<Pos> actual) {
        Set<Pos> got = set(actual);
        Set<Pos> missing = new HashSet<>(expected);
        Set<Pos> extra = new HashSet<>(got);
        missing.removeAll(got);
        extra.removeAll(expected);
        if (!missing.isEmpty() || !extra.isEmpty()) {
            fail("leaves differ — expected but not returned: " + sorted(missing)
                    + "; returned but not expected: " + sorted(extra));
        }
    }

    private static List<String> sorted(Collection<Pos> positions) {
        List<String> lines = new ArrayList<>();
        for (Pos q : positions) lines.add(q.x() + "/" + q.y() + "/" + q.z());
        Collections.sort(lines);
        return lines;
    }

    private static int manhattan(Collection<Pos> logs, Pos p) {
        int best = Integer.MAX_VALUE;
        for (Pos q : logs) {
            best = Math.min(best, Math.abs(q.x() - p.x()) + Math.abs(q.y() - p.y()) + Math.abs(q.z() - p.z()));
        }
        return best;
    }

    /**
     * A vanilla huge fungus: a straight stem under a loose cap of wart blocks.
     * The cap begins some levels below the top of the stem — its lower levels are
     * a rim with gaps and nothing underneath, the upper ones a disc with holes and
     * a shroomlight here and there. Returns the blocks of the cap.
     */
    private static Set<Pos> fungus(Fake f, int bx, int by, int bz, int height, Material trunk, Material wart) {
        Set<Pos> cap = new HashSet<>();
        for (int y = 0; y < height; y++) f.set(bx, by + y, bz, trunk);
        int brim = height - Math.min(5, height); // the lowest level of the cap
        for (int y = brim; y <= height; y++) {
            int radius = y < height - 1 ? 2 : 1; // the top levels narrow down
            boolean rim = y < brim + 3;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dz == 0 && y < height) continue; // the stem itself
                    boolean edge = Math.abs(dx) == radius || Math.abs(dz) == radius;
                    boolean corner = Math.abs(dx) == radius && Math.abs(dz) == radius;
                    int roll = Math.floorMod(dx * 7 + dz * 13 + y * 5 + height, 10); // stands in for the generator's dice
                    if (rim && !edge) continue; // hollow under the rim
                    if (!rim && !edge && roll < 7) continue; // holes inside the disc
                    if (edge && roll < (corner ? 3 : 1)) continue; // gaps in the rim
                    f.set(bx + dx, by + y, bz + dz, !edge && !rim && roll == 9 ? Material.SHROOMLIGHT : wart);
                    cap.add(p(bx + dx, by + y, bz + dz));
                }
            }
        }
        return cap;
    }

    /**
     * "Nearest fungus" written independently: every cap block within six blocks
     * of the cut stems that is nearer to them than to any standing stem of the same wood goes.
     */
    private static Set<Pos> nearestCap(Fake f, Collection<Pos> cutLogs, Material trunk) {
        Set<Pos> cut = new HashSet<>(cutLogs);
        List<Pos> kept = new ArrayList<>();
        for (Map.Entry<Pos, Material> e : f.blocks.entrySet()) {
            if (e.getValue() == trunk && !cut.contains(e.getKey())) kept.add(e.getKey());
        }
        Set<Pos> goes = new HashSet<>();
        for (Map.Entry<Pos, Material> e : f.blocks.entrySet()) {
            if (!TreeDetector.isCrown(e.getValue(), trunk)) continue;
            int toCut = manhattan(cutLogs, e.getKey());
            if (toCut <= LEAF_RANGE && (kept.isEmpty() || toCut < manhattan(kept, e.getKey()))) goes.add(e.getKey());
        }
        return goes;
    }

    @Test
    void cutsExactlyOneOakAmongTouchingCanopies() {
        Fake f = new Fake();
        Set<Pos> a = oak(f, -3, 100, 9, 5, OAK, OAK_LEAVES);
        Set<Pos> b = oak(f, 3, 100, 9, 5, OAK, OAK_LEAVES);
        Set<Pos> c = oak(f, 0, 100, 13, 5, OAK, OAK_LEAVES);

        List<Pos> logs = TreeDetector.findTree(f, -3, 100, 9, MAX, true);
        assertEquals(column(-3, 100, 9, 5), set(logs), "only the cut tree's logs");
        for (Pos q : logs) f.blocks.remove(q);
        List<Pos> leaves = TreeDetector.felledLeaves(f, logs, OAK, LEAF_RANGE);

        // Nearest-tree rule, to the leaf; and a superset of what vanilla decay would take
        assertSameLeaves(nearestTree(f, logs), leaves);
        assertTrue(set(leaves).containsAll(vanillaDecay(f)));
        // And not a single leaf that belongs to a neighbour only
        Set<Pos> theirs = new HashSet<>(b);
        theirs.addAll(c);
        theirs.removeAll(a);
        for (Pos q : leaves) assertFalse(theirs.contains(q), "a neighbour's leaf was cut: " + q);
        // No leaf stump is left on the neighbour: the whole strip of the cut tree's
        // canopy that used to hang within reach of the neighbour's trunk goes…
        assertTrue(leaves.contains(p(-2, 103, 11)), "the edge next to the neighbour goes");
        assertTrue(leaves.contains(p(-1, 103, 8)), "and the leaves four steps from the neighbour's trunk");
        assertTrue(leaves.contains(p(-1, 102, 7)), "up to the far corner of the cut canopy");
        // …so that whatever of its canopy stays touches a leaf of a neighbour
        for (Pos q : a) {
            if (leaves.contains(q)) continue;
            boolean touchesTheirs = false;
            for (int[] d : FACES) {
                if (theirs.contains(p(q.x() + d[0], q.y() + d[1], q.z() + d[2]))) touchesTheirs = true;
            }
            assertTrue(touchesTheirs, "a leaf of the cut tree was left hanging on its own: " + q);
        }
        // The neighbours are still standing
        assertEquals(column(3, 100, 9, 5).size(), logsOf(f, column(3, 100, 9, 5)));
        assertEquals(column(0, 100, 13, 5).size(), logsOf(f, column(0, 100, 13, 5)));
    }

    private static int logsOf(Fake f, Set<Pos> positions) {
        return logsOfKind(f, positions, OAK);
    }

    private static int logsOfKind(Fake f, Set<Pos> positions, Material log) {
        int n = 0;
        for (Pos q : positions) if (f.type(q.x(), q.y(), q.z()) == log) n++;
        return n;
    }

    @Test
    void anotherWoodIsAnotherTreeEvenWhenTrunksTouch() {
        Fake f = new Fake();
        oak(f, 0, 100, 0, 5, OAK, OAK_LEAVES);
        oak(f, 1, 100, 0, 5, BIRCH, BIRCH_LEAVES);
        assertEquals(column(0, 100, 0, 5), set(TreeDetector.findTree(f, 0, 100, 0, MAX, true)));
    }

    @Test
    void aTrunkTouchingAtACornerIsAnotherTree() {
        Fake f = new Fake();
        oak(f, 0, 100, 0, 5, OAK, OAK_LEAVES);
        oak(f, 1, 100, 1, 5, OAK, OAK_LEAVES);
        assertEquals(column(0, 100, 0, 5), set(TreeDetector.findTree(f, 0, 100, 0, MAX, true)));
    }

    @Test
    void aNeighbourWithATouchingCanopyKeepsIt() {
        Fake f = new Fake();
        Set<Pos> canopy = oak(f, 0, 100, 0, 5, OAK, OAK_LEAVES);
        oak(f, 5, 100, 0, 5, OAK, OAK_LEAVES);
        List<Pos> leaves = fell(f, 0, 100, 0);
        assertEquals(5, logsOf(f, column(5, 100, 0, 5)), "the neighbour is still standing");
        assertSameLeaves(nearestTree(f, column(0, 100, 0, 5)), leaves);
        // Grown together along x = 2 | 3: the cut tree's edge goes, the neighbour's stays
        assertTrue(leaves.contains(p(1, 102, 0)), "the cut tree's leaf next to the far trunk goes");
        assertTrue(leaves.contains(p(2, 102, 0)), "the cut tree's very edge goes");
        assertEquals(OAK_LEAVES, f.type(3, 102, 0), "the neighbour's edge leaf stays");
        assertEquals(OAK_LEAVES, f.type(4, 102, 0), "leaves next to the neighbour's trunk stay");
        assertTrue(leaves.contains(p(-2, 102, 0)), "the far side of the cut tree is gone");
        assertFalse(leaves.contains(p(4, 102, 0)), "and the neighbour's leaf is not even listed");
        assertTrue(canopy.contains(p(2, 102, 0)));
    }

    @Test
    void aGrownTogetherCanopyIsSplitDownTheMiddle() {
        // The field case: two oaks and a taller one behind them, canopies grown into one
        Fake f = new Fake();
        Set<Pos> a = oak(f, -3, 100, 9, 5, OAK, OAK_LEAVES);
        Set<Pos> b = oak(f, 3, 100, 9, 5, OAK, OAK_LEAVES);
        Set<Pos> c = oak(f, 0, 100, 13, 7, OAK, OAK_LEAVES);
        List<Pos> cut = TreeDetector.findTree(f, -3, 100, 9, MAX, true);
        assertEquals(5, cut.size());
        for (Pos q : cut) f.blocks.remove(q);
        List<Pos> leaves = TreeDetector.felledLeaves(f, cut, OAK, LEAF_RANGE);

        // What vanilla decay leaves behind is not good enough: the cut tree's leaves
        // that merely hang within reach of a neighbour's trunk
        Set<Pos> overhang = set(leaves);
        overhang.removeAll(vanillaDecay(f));
        assertFalse(overhang.isEmpty(), "the scenario must have leaves a neighbour's trunk reaches");

        // Nearest tree, to the leaf: the cut tree's whole side goes…
        assertSameLeaves(nearestTree(f, cut), leaves);
        Map<Pos, Integer> fromCut = steps(cut, f);
        Map<Pos, Integer> fromTheirs = steps(standingLogs(f), f);
        for (Pos q : a) {
            boolean tie = fromTheirs.containsKey(q) && fromTheirs.get(q).equals(fromCut.get(q));
            if (!tie && !leaves.contains(q)) fail("a leaf of the cut tree was left hanging: " + q);
        }
        // …and a neighbour keeps every leaf that is at least as near to it — only an
        // edge leaf of its canopy grown into the cut tree's side goes with that side
        Set<Pos> theirs = new HashSet<>(b);
        theirs.addAll(c);
        theirs.removeAll(a);
        for (Pos q : theirs) {
            boolean nearerToCut = fromCut.containsKey(q) && (!fromTheirs.containsKey(q) || fromCut.get(q) < fromTheirs.get(q));
            if (!nearerToCut) assertFalse(leaves.contains(q), "a leaf nearer to a neighbour was cut: " + q);
        }
        assertTrue(leaves.contains(p(-2, 104, 11)), "the neighbour's edge leaf inside the cut canopy goes");
        assertFalse(leaves.contains(p(-1, 104, 11)), "the next one, nearer to its own trunk, stays");
        // No log of the neighbours was touched
        assertEquals(5, logsOf(f, column(3, 100, 9, 5)));
        assertEquals(7, logsOf(f, column(0, 100, 13, 7)));
    }

    @Test
    void theWholeTreeFallsFromAnyCut() {
        Fake f = new Fake();
        oak(f, 0, 100, 0, 6, OAK, OAK_LEAVES);
        Set<Pos> whole = column(0, 100, 0, 6);
        // halfway up the trunk, at the top trunk log, at the base — one and the same tree
        assertEquals(whole, set(TreeDetector.findTree(f, 0, 102, 0, MAX, true)), "cut halfway up");
        assertEquals(whole, set(TreeDetector.findTree(f, 0, 105, 0, MAX, true)), "cut at the top trunk log");
        assertEquals(whole, set(TreeDetector.findTree(f, 0, 100, 0, MAX, true)), "cut at the base");
        // The detector only looks: nothing has been taken out yet
        for (Pos q : whole) assertEquals(OAK, f.type(q.x(), q.y(), q.z()));
    }

    @Test
    void cuttingABranchFellsTheWholeTree() {
        Fake f = new Fake();
        // a cherry: a trunk with a branch that goes out and droops down
        for (int y = 0; y < 5; y++) f.set(0, 100 + y, 0, OAK);
        f.set(0, 99, 0, Material.DIRT);
        f.set(1, 103, 0, OAK);
        f.set(2, 103, 0, OAK);
        f.set(2, 102, 0, OAK);
        f.set(2, 101, 0, OAK);
        blob(f, 2, 104, 0, OAK_LEAVES);
        blob(f, 0, 105, 0, OAK_LEAVES);
        Set<Pos> whole = new HashSet<>(column(0, 100, 0, 5));
        whole.addAll(List.of(p(1, 103, 0), p(2, 103, 0), p(2, 102, 0), p(2, 101, 0)));
        // the lowest log of the drooping branch is as good a place to cut as any
        assertEquals(whole, set(TreeDetector.findTree(f, 2, 101, 0, MAX, true)), "cut at the branch tip");
        assertEquals(whole, set(TreeDetector.findTree(f, 1, 103, 0, MAX, true)), "cut where the branch leaves the trunk");
        assertEquals(whole, set(TreeDetector.findTree(f, 0, 100, 0, MAX, true)), "cut at the base");
    }

    @Test
    void aTrunkOnUnevenGroundFallsToItsLowestLog() {
        Fake f = new Fake();
        // a 2x2 trunk, one column reaching two blocks further down a slope
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x <= 1; x++) {
                for (int z = 0; z <= 1; z++) f.set(x, 100 + y, z, OAK);
            }
        }
        f.set(0, 99, 0, OAK);
        f.set(0, 98, 0, OAK);
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) {
                if (f.type(x, 99, z) == Material.AIR) f.set(x, 99, z, Material.DIRT);
            }
        }
        f.set(0, 97, 0, Material.DIRT);
        blob(f, 0, 104, 0, OAK_LEAVES);
        Set<Pos> whole = new HashSet<>();
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x <= 1; x++) {
                for (int z = 0; z <= 1; z++) whole.add(p(x, 100 + y, z));
            }
        }
        whole.add(p(0, 99, 0));
        whole.add(p(0, 98, 0));
        assertEquals(18, whole.size());
        assertEquals(whole, set(TreeDetector.findTree(f, 1, 101, 1, MAX, true)), "cut in the short column");
        assertEquals(whole, set(TreeDetector.findTree(f, 0, 103, 0, MAX, true)), "cut at the top");
    }

    @Test
    void aCornerBranchBelowTheCutFallsToo() {
        Fake f = new Fake();
        for (int y = 0; y < 8; y++) f.set(0, 100 + y, 0, OAK);
        f.set(0, 99, 0, Material.DIRT);
        // a giant-jungle style branch whose first log shares only a corner with the trunk
        f.set(1, 103, 1, OAK);
        f.set(1, 104, 2, OAK);
        f.set(2, 105, 2, OAK);
        blob(f, 2, 105, 2, OAK_LEAVES);
        blob(f, 0, 109, 0, OAK_LEAVES);
        Set<Pos> whole = new HashSet<>(column(0, 100, 0, 8));
        whole.addAll(List.of(p(1, 103, 1), p(1, 104, 2), p(2, 105, 2)));
        assertEquals(whole, set(TreeDetector.findTree(f, 0, 106, 0, MAX, true)), "cut above the branch");
        assertEquals(whole, set(TreeDetector.findTree(f, 0, 100, 0, MAX, true)), "cut at the base");
    }

    @Test
    void aLogStructureWithoutLeavesIsABuild() {
        Fake f = new Fake();
        for (int x = 0; x <= 4; x++) {
            for (int y = 100; y <= 102; y++) f.set(x, y, 0, OAK);
            f.set(x, 99, 0, Material.DIRT);
        }
        assertNull(TreeDetector.findTree(f, 2, 100, 0, MAX, true), "a wall is not a tree");
        assertEquals(15, TreeDetector.findTree(f, 2, 100, 0, MAX, false).size());
    }

    @Test
    void aTreeOverTheLimitIsLeftAlone() {
        Fake f = new Fake();
        for (int y = 0; y < 300; y++) f.set(0, 100 + y, 0, OAK);
        f.set(0, 99, 0, Material.DIRT);
        blob(f, 0, 399, 0, OAK_LEAVES);
        assertNull(TreeDetector.findTree(f, 0, 100, 0, MAX, true));
        assertNotNull(TreeDetector.findTree(f, 0, 100, 0, 1000, true));
    }

    @Test
    void placedLeavesNeverRot() {
        Fake f = new Fake();
        Set<Pos> canopy = oak(f, 0, 100, 0, 5, OAK, OAK_LEAVES);
        List<Pos> placed = new ArrayList<>();
        for (Pos q : canopy) {
            if (f.type(q.x(), q.y(), q.z()) == OAK_LEAVES && placed.size() < 10) placed.add(q);
        }
        f.placedLeaves.addAll(placed);
        Set<Pos> expected = new HashSet<>();
        for (Pos q : canopy) {
            if (f.type(q.x(), q.y(), q.z()) == OAK_LEAVES && !placed.contains(q)) expected.add(q);
        }
        List<Pos> leaves = fell(f, 0, 100, 0);
        for (Pos q : placed) {
            assertFalse(leaves.contains(q), "a player-placed leaf was cut: " + q);
            assertEquals(OAK_LEAVES, f.type(q.x(), q.y(), q.z()));
        }
        assertEquals(expected, set(leaves), "everything else rots");
        assertEquals(10, placed.size());
    }

    @Test
    void followsABranchThatGrowsDownward() {
        Fake f = new Fake();
        for (int y = 0; y < 5; y++) f.set(0, 100 + y, 0, OAK);
        f.set(0, 99, 0, Material.DIRT);
        // two steps sideways, then down twice — a drooping cherry branch
        f.set(1, 103, 0, OAK);
        f.set(2, 103, 0, OAK);
        f.set(2, 102, 0, OAK);
        f.set(2, 101, 0, OAK);
        blob(f, 2, 104, 0, OAK_LEAVES);
        blob(f, 0, 105, 0, OAK_LEAVES);
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertEquals(9, logs.size());
        assertTrue(logs.containsAll(List.of(p(1, 103, 0), p(2, 103, 0), p(2, 102, 0), p(2, 101, 0))));
    }

    @Test
    void picksUpABranchAttachedOnlyAtACorner() {
        Fake f = new Fake();
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x <= 1; x++) {
                for (int z = 0; z <= 1; z++) f.set(x, 100 + y, z, OAK);
            }
        }
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) f.set(x, 99, z, Material.DIRT);
        }
        // a giant jungle branch: its first log shares only a corner with the trunk
        f.set(2, 105, 2, OAK);
        f.set(2, 106, 3, OAK);
        f.set(3, 107, 3, OAK);
        blob(f, 3, 107, 3, OAK_LEAVES);
        blob(f, 0, 109, 0, OAK_LEAVES);
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertEquals(32 + 3, logs.size());
        assertTrue(logs.containsAll(List.of(p(2, 105, 2), p(2, 106, 3), p(3, 107, 3))));
    }

    @Test
    void aLogThatRestsOnSomethingIsNeverSwallowed() {
        Fake f = new Fake();
        Set<Pos> canopy = oak(f, 0, 100, 0, 5, OAK, OAK_LEAVES);
        // same wood, touching the trunk at an edge, but standing on stone: part of a build
        f.set(1, 102, 1, OAK);
        f.set(1, 101, 1, Material.STONE);
        assertEquals(column(0, 100, 0, 5), set(TreeDetector.findTree(f, 0, 100, 0, MAX, true)));
        assertTrue(canopy.size() > 0);
    }

    @Test
    void aVineOrAPlantUnderABranchIsNoGround() {
        Fake f = new Fake();
        for (int y = 0; y < 5; y++) f.set(0, 100 + y, 0, OAK);
        f.set(0, 99, 0, Material.DIRT);
        // a jungle-style branch stepping up and sideways over vines and moss
        f.set(0, 105, 1, OAK);
        f.set(0, 105, 2, OAK);
        f.set(0, 106, 3, OAK);
        f.set(0, 105, 3, Material.VINE);
        f.set(0, 107, 4, OAK);
        f.set(0, 106, 4, Material.MOSS_CARPET);
        // a stub touching that branch at an edge only, hanging over a vine
        f.set(1, 105, 3, OAK);
        f.set(1, 104, 3, Material.VINE);
        blob(f, 0, 108, 4, OAK_LEAVES);
        blob(f, 0, 105, 0, OAK_LEAVES);
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertEquals(10, logs.size());
        assertTrue(logs.containsAll(List.of(p(0, 105, 1), p(0, 105, 2), p(0, 106, 3), p(0, 107, 4), p(1, 105, 3))));
    }

    @Test
    void followsTheDiagonalBendOfAnAcacia() {
        Fake f = new Fake();
        for (int y = 0; y < 5; y++) f.set(0, 100 + y, 0, OAK);
        f.set(0, 99, 0, Material.DIRT);
        f.set(1, 105, 0, OAK);
        f.set(2, 106, 0, OAK);
        f.set(3, 107, 0, OAK);
        blob(f, 3, 108, 0, OAK_LEAVES);
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertEquals(8, logs.size());
        assertTrue(logs.containsAll(List.of(p(1, 105, 0), p(2, 106, 0), p(3, 107, 0))));
    }

    @Test
    void aDarkOakKeepsItsHangingStubs() {
        Fake f = new Fake();
        // 2x2 trunk that shifts one block sideways while growing
        for (int y = 0; y < 6; y++) {
            int shift = y >= 3 ? 1 : 0;
            for (int x = 0; x <= 1; x++) {
                for (int z = 0; z <= 1; z++) f.set(x + shift, 100 + y, z, OAK);
            }
        }
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) f.set(x, 99, z, Material.DIRT);
        }
        // stubs hanging in the canopy around the unshifted footprint
        f.set(-1, 104, 0, OAK);
        f.set(-1, 103, 0, OAK);
        f.set(-1, 104, 1, OAK);
        f.set(-1, 103, 1, OAK);
        f.set(-1, 102, 1, OAK);
        blob(f, 0, 106, 0, OAK_LEAVES);
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertEquals(24 + 5, logs.size());
        assertTrue(logs.containsAll(List.of(p(-1, 104, 0), p(-1, 103, 0), p(-1, 104, 1), p(-1, 103, 1), p(-1, 102, 1))));
    }

    @Test
    void leavesCanBeLeftAlone() {
        Fake f = new Fake();
        oak(f, 0, 100, 0, 5, OAK, OAK_LEAVES);
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertTrue(TreeDetector.felledLeaves(f, logs, OAK, 0).isEmpty());
    }

    @Test
    void aLoneLogIsNoTree() {
        Fake f = new Fake();
        f.set(0, 100, 0, Material.OAK_WOOD);
        f.set(0, 99, 0, Material.DIRT);
        assertNull(TreeDetector.findTree(f, 0, 100, 0, MAX, true));
        assertTrue(TreeDetector.isFellableLog(Material.CRIMSON_STEM), "nether stems are felled too");
        assertTrue(TreeDetector.isLog(Material.CRIMSON_STEM), "and count as logs next to leaves");
    }

    @Test
    void aCrimsonFungusFallsWhole() {
        Fake f = new Fake();
        Set<Pos> cap = fungus(f, 0, 100, 0, 8, CRIMSON, WART);
        // a single wart block hanging free outside the cap — vanilla drops those at random
        for (int dz = -1; dz <= 1; dz++) {
            f.blocks.remove(p(2, 107, dz));
            cap.remove(p(2, 107, dz));
        }
        f.set(3, 108, 0, WART);
        cap.add(p(3, 108, 0));
        assertTrue(cap.size() > 20, "the cap must be worth felling");

        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertEquals(column(0, 100, 0, 8), set(logs), "a straight stem, and nothing else");
        for (Pos q : logs) f.blocks.remove(q);
        List<Pos> felled = TreeDetector.felledLeaves(f, logs, CRIMSON, LEAF_RANGE);

        assertSameLeaves(nearestCap(f, logs, CRIMSON), felled);
        assertEquals(cap, set(felled), "the whole cap goes, loose blocks included");
        assertTrue(felled.contains(p(3, 108, 0)), "blocks are taken by distance, not by touching");
    }

    @Test
    void aFungusAmongFungiFellsAlone() {
        Fake f = new Fake();
        Set<Pos> a = fungus(f, 0, 100, 0, 8, CRIMSON, WART);
        Set<Pos> b = fungus(f, 4, 100, 2, 6, CRIMSON, WART); // grown into the first one's cap
        List<Pos> cut = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertEquals(8, cut.size(), "only the cut fungus' stem");
        for (Pos q : cut) f.blocks.remove(q);
        List<Pos> felled = TreeDetector.felledLeaves(f, cut, CRIMSON, LEAF_RANGE);

        assertSameLeaves(nearestCap(f, cut, CRIMSON), felled);
        assertEquals(6, logsOfKind(f, column(4, 100, 2, 6), CRIMSON), "the neighbour's stem is still standing");
        // every cap block that stays lies at least as near to the neighbour as to the cut stem
        Map<Pos, Integer> fromCut = new HashMap<>();
        for (Pos q : f.blocks.keySet()) fromCut.put(q, manhattan(cut, q));
        for (Pos q : f.blocks.keySet()) {
            if (f.type(q.x(), q.y(), q.z()) != WART && f.type(q.x(), q.y(), q.z()) != Material.SHROOMLIGHT) continue;
            if (!felled.contains(q)) {
                assertTrue(manhattan(column(4, 100, 2, 6), q) <= manhattan(cut, q),
                        "a block of the cut cap was left hanging: " + q);
            } else {
                assertFalse(b.contains(q) && !a.contains(q) && manhattan(column(4, 100, 2, 6), q) <= manhattan(cut, q),
                        "a block nearer to the neighbour was cut: " + q);
            }
        }
    }

    @Test
    void aStemColumnWithoutACapIsABuild() {
        Fake f = new Fake();
        for (int y = 0; y < 5; y++) f.set(0, 100 + y, 0, CRIMSON);
        f.set(0, 99, 0, Material.CRIMSON_NYLIUM);
        assertNull(TreeDetector.findTree(f, 0, 100, 0, MAX, true), "stems stacked by a player are not a tree");
        assertEquals(5, TreeDetector.findTree(f, 0, 100, 0, MAX, false).size());
    }

    @Test
    void aHugeFungusFellsAllItsColumns() {
        // the rare giant: a 3x3 stem
        Fake f = new Fake();
        for (int y = 0; y < 12; y++) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) f.set(x, 100 + y, z, CRIMSON);
            }
        }
        Set<Pos> cap = new HashSet<>();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                f.set(x, 112, z, (x + z) % 3 == 0 ? Material.SHROOMLIGHT : WART);
                cap.add(p(x, 112, z));
            }
        }
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        assertNotNull(logs, "a giant is a tree");
        assertEquals(9 * 12, logs.size(), "all nine columns");
        for (Pos q : logs) f.blocks.remove(q);
        List<Pos> felled = TreeDetector.felledLeaves(f, logs, CRIMSON, LEAF_RANGE);
        assertSameLeaves(nearestCap(f, logs, CRIMSON), felled);
        assertEquals(cap, set(felled), "and its whole cap");
    }

    @Test
    void aWarpedFungusLeavesCrimsonWartsAlone() {
        Fake f = new Fake();
        Set<Pos> cap = fungus(f, 0, 100, 0, 7, WARPED, WARPED_WART);
        // crimson wart blocks right next to its stem on the ground: a player's build
        f.set(1, 100, 0, WART);
        f.set(2, 100, 0, WART);
        f.set(1, 101, 0, WART);
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        for (Pos q : logs) f.blocks.remove(q);
        List<Pos> felled = TreeDetector.felledLeaves(f, logs, WARPED, LEAF_RANGE);
        assertSameLeaves(nearestCap(f, logs, WARPED), felled);
        assertEquals(cap, set(felled), "its own cap goes");
        for (Pos q : List.of(p(1, 100, 0), p(2, 100, 0), p(1, 101, 0))) {
            assertFalse(felled.contains(q), "a crimson block was cut by a warped fungus: " + q);
        }
    }

    @Test
    void aWartBlockFarFromTheStemIsLeftAlone() {
        Fake f = new Fake();
        fungus(f, 0, 100, 0, 6, CRIMSON, WART);
        // a pile of wart blocks on the ground a little way off
        for (int x = 8; x <= 10; x++) {
            for (int z = -1; z <= 1; z++) f.set(x, 100, z, WART);
        }
        List<Pos> logs = TreeDetector.findTree(f, 0, 100, 0, MAX, true);
        for (Pos q : logs) f.blocks.remove(q);
        List<Pos> felled = TreeDetector.felledLeaves(f, logs, CRIMSON, LEAF_RANGE);
        assertSameLeaves(nearestCap(f, logs, CRIMSON), felled);
        for (int x = 8; x <= 10; x++) {
            for (int z = -1; z <= 1; z++) assertFalse(felled.contains(p(x, 100, z)), "a far block was cut");
        }
    }
}
