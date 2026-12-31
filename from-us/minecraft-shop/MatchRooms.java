package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Between the arena and the rooms. {@link Rooms}, {@link ShopHall} and {@link RoomCam}
 * are young code, so nothing they do may cost the arena a fight or a viewer a soldier: every call into them is caught, and a mistake closes the shop
 * and brings everybody home. Off until the crew types "/arena shop open". Nothing a viewer owns is touched here: a soldier in the shop is only a body.
 */
final class MatchRooms implements RoomHost {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    /** On its way out of the arena. */
    private static final class Way {
        final Viewers.Viewer v;
        final Mob mob;
        final long since;
        final Runnable gone;

        Way(Viewers.Viewer v, Mob mob, long since, Runnable gone) {
            this.v = v;
            this.mob = mob;
            this.since = since;
            this.gone = gone;
        }
    }

    private final Match match;
    private Rooms rooms;
    private RoomCam cam;
    /** Why the shop was shut down by a mistake, "" = all is well. */
    private String broken = "";
    private final Map<String, Way> leaving = new HashMap<>();
    /** Every body in a room, whatever the rooms themselves know: there is never a second one. */
    private final Map<String, Mob> bodies = new HashMap<>();
    private final Map<String, Viewers.Viewer> owners = new HashMap<>();
    private final Set<Long> forced = new HashSet<>();

    MatchRooms(Match match) { this.match = match; }

    private ArenaConfig cfg() { return match.config(); }

    private long now() { return level().getServer().getTickCount(); }

    private boolean ready() { return broken.isEmpty() && rooms != null; }

    // ---- what the arena asks ------------------------------------------------------------------------------------

    void tick() {
        if (!cfg().shopRoom || cfg().center == null || !broken.isEmpty()) return;
        if (rooms == null) {
            guarded("start", () -> {
                rooms = new Rooms(this);
                cam = new RoomCam(this, rooms.hall());
                rooms.open(cfg().shopOpen);
            });
            return;
        }
        if (now() % 20 == 3) for (Way w : new ArrayList<>(leaving.values())) // the walk never ends if something took its body away
            if (w.mob != null && (w.mob.isRemoved() || !w.mob.isAlive()) || now() - w.since > 20 * 120) out(w);
        guarded("tick", () -> {
            rooms.tick();
            cam.tick();
        });
    }

    /** true = it was a command of the shop. */
    boolean chat(Viewers.Viewer v, String text) {
        return cfg().shopRoom && ready() && text != null && ask("chat", false, () -> rooms.chat(v, text));
    }

    /** Not in the arena: no seat, no second soldier. */
    boolean away(Viewers.Viewer v) { return ready() && v != null && ask("away", false, () -> rooms.away(v)); }

    /** Its body, on the way out or in a room; null = none. */
    Mob soldier(Viewers.Viewer v) {
        if (!ready() || v == null) return null;
        Way w = leaving.get(v.id);
        Mob m = w != null ? w.mob : bodies.get(v.id);
        return m != null && m.isAlive() && !m.isRemoved() ? m : null;
    }

    /** It is needed in the arena (or thrown out): after this it has no body anywhere, and nothing planned for it happens. */
    void callHome(Viewers.Viewer v) {
        if (!away(v)) return;
        Way w = leaving.remove(v.id);
        if (w != null) match.dropWalker(w.mob);
        guarded("callHome", () -> rooms.callHome(v));
        dropBody(v.id);
        if (away(v)) fail("callHome", new IllegalStateException(v.name + " is still away"));
    }

    /** A big mode begins, the arena is cleared: nobody is anywhere. Seats come from the arena itself. */
    void allHome() {
        for (Way w : new ArrayList<>(leaving.values())) match.dropWalker(w.mob);
        leaving.clear();
        if (ready()) guarded("allHome", rooms::allHome);
        for (String id : new ArrayList<>(bodies.keySet())) dropBody(id);
    }

    /** The server stops: nothing stays loaded. */
    void close() {
        allHome();
        release();
    }

    private void release() {
        for (long at : forced) level().setChunkForced(net.minecraft.world.level.ChunkPos.getX(at), net.minecraft.world.level.ChunkPos.getZ(at), false);
        forced.clear();
    }

    boolean films(ServerPlayer p) { return ready() && cam != null && ask("films", false, () -> cam.films(p)); }

    void left(ServerPlayer p) { if (ready() && cam != null) guarded("left", () -> cam.left(p)); }

    /** It traded, in Discord or in the chat: its soldier gets up and goes to the shop, a second later and only if it is free. */
    void errand(Viewers.Viewer v) {
        if (!cfg().shopRoom || !ready() || v == null) return;
        ClayArena.later(20, () -> { // (never inside a trade; who trades from Discord without being here is a Viewer only for that request)
            if (ClayArena.match() == match && ready() && match.viewers.get(v.id) == v) guarded("errand", () -> rooms.errand(v));
        });
    }

    // ---- for the crew ---------------------------------------------------------------------------------------------

    String open(boolean yes) {
        ArenaConfig cfg = cfg();
        if (cfg.center == null) return "Build the arena first: /arena setup";
        if (yes) {
            if (!broken.isEmpty() || unbuilt()) { // tried again from the start
                broken = "";
                rooms = null;
                cam = null;
                release();
            }
            cfg.shopRoom = true;
        }
        cfg.shopOpen = yes;
        ConfigIO.save(cfg);
        if (ready()) guarded("open", () -> rooms.open(yes));
        return (yes ? "The shop opens as soon as its hall stands, at " : "The shop closes, everybody walks out. It is at ") + shopMiddle().toShortString();
    }

    /** Where its hall will stand: under this player's feet. Only before it is built. */
    String place(ServerPlayer p) {
        if (rooms != null && !unbuilt()) return "The hall is there already or being built: /arena shop status";
        if (p.serverLevel() != level()) return "It has to be in the arena's own world";
        BlockPos at = p.blockPosition().below();
        for (int[] c : new int[][]{cfg().center, cfg().versusCenter, cfg().rvbCenter, cfg().extractionCenter}) // nearer, and its TV would be taken for one of the arena's
            if (c != null && c.length == 3 && Math.abs(at.getX() - c[0]) + Math.abs(at.getZ() - c[2]) < 400) return "Too close to an arena: at least 400 blocks away";
        cfg().shopMiddle = new int[]{at.getX(), at.getY(), at.getZ()};
        ConfigIO.save(cfg());
        return "The shop's hall will stand around " + at.toShortString() + ". Now /arena shop open";
    }

    /** Something stood in the way of its hall. */
    private boolean unbuilt() { return ready() && ask("problem", null, () -> rooms.hall().problem()) != null; }

    String status() {
        if (!cfg().shopRoom) return "No shop yet: /arena shop open builds it at " + (cfg().center == null ? "(no arena)" : shopMiddle().toShortString());
        if (!broken.isEmpty()) return "The shop is shut because of a mistake in " + broken + ". /arena shop open tries again";
        if (rooms == null) return "The shop starts";
        String problem = ask("problem", null, () -> rooms.hall().problem());
        return "Shop at " + shopMiddle().toShortString() + ": " + ask("status", "?", rooms::status) + (problem == null ? "" : ". NOT BUILT: " + problem)
                + " | bodies " + bodies.size() + ", on the way out " + leaving.size() + ", chunks kept " + forced.size();
    }

    String film(ServerPlayer p, String room) {
        if (!ready() || cam == null) return "There is no shop yet: /arena shop open";
        return ask("camera", "That didn't work, see the log", () -> cam.command(p, room));
    }

    // ---- a mistake in there stays in there ---------------------------------------------------------------------

    private void guarded(String what, Runnable r) {
        ask(what, null, () -> {
            r.run();
            return null;
        });
    }

    private <T> T ask(String what, T otherwise, Supplier<T> r) {
        try {
            return r.get();
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            fail(what, e);
            return otherwise;
        }
    }

    private void fail(String what, Throwable e) {
        if (!broken.isEmpty()) return;
        broken = what + " (" + e + ")"; // first: from here on nobody is away any more
        ClayArena.LOGGER.error("Clay Arena shop: shut because of a mistake in {}, everybody goes back to the arena", what, e);
        Set<Viewers.Viewer> back = new HashSet<>(owners.values());
        for (Way w : new ArrayList<>(leaving.values())) {
            back.add(w.v);
            match.dropWalker(w.mob);
        }
        leaving.clear();
        for (String id : new ArrayList<>(bodies.keySet())) dropBody(id);
        ClayArena.later(1, () -> { // not in the middle of whatever was just going on
            if (ClayArena.match() == match) for (Viewers.Viewer v : back) match.seat(v);
        });
    }

    private void dropBody(String id) {
        owners.remove(id);
        Mob m = bodies.remove(id);
        if (m != null && !m.isRemoved()) match.dropWalker(m);
    }

    // ---- what the rooms may use --------------------------------------------------------------------------------

    @Override public ServerLevel level() { return match.level(); }

    @Override public BlockPos shopMiddle() {
        int[] at = cfg().shopMiddle, c = cfg().center;
        return at != null && at.length == 3 ? new BlockPos(at[0], at[1], at[2]) : new BlockPos(c[0] + 1200, Math.min(c[1] + 40, 280), c[2] + 400);
    }

    @Override public No whyNot(Viewers.Viewer v) {
        if (match.big() || match.rvb.building() || match.ex.building() || match.versus.building()) return No.BIG_MODE;
        if (match.fighting(v) >= 0 || match.isNext(v) || match.walkingOut(v) != null) return No.FIGHT;
        return match.hasPlace(v) && !v.away ? null : No.NOT_HERE;
    }

    @Override public void leaveArena(Viewers.Viewer v, Runnable gone) {
        Mob m = match.standUp(v);
        Way w = new Way(v, m, now(), gone);
        leaving.put(v.id, w);
        if (m != null && match.walkMode()) match.walkTo(m, match.nearestDoor(m.position()), 0.5, () -> out(w));
        else ClayArena.later(1, () -> out(w)); // never inside this call
    }

    /** Out of the arena, if it wasn't called back meanwhile. */
    private void out(Way w) {
        if (leaving.get(w.v.id) != w) return;
        leaving.remove(w.v.id);
        match.dropWalker(w.mob);
        if (ready()) guarded("leaveArena", w.gone);
    }

    @Override public void enterArena(Viewers.Viewer v) {
        Way w = leaving.remove(v.id);
        if (w != null) match.dropWalker(w.mob);
        dropBody(v.id);
        match.seat(v);
    }

    @Override public Mob spawn(Viewers.Viewer v, Vec3 at, float yaw) {
        dropBody(v.id);
        Mob m = Soldiers.spawnAudience(level(), at, yaw, v.material, cfg(), v.name, v);
        m.setCanPickUpLoot(false);
        bodies.put(v.id, m);
        owners.put(v.id, v);
        return m;
    }

    @Override public void walk(Mob m, Vec3 to, Runnable there) {
        match.walkTo(m, to, 0.35, () -> {
            if (m.isRemoved()) return;
            m.getNavigation().stop();
            m.teleportTo(to.x, to.y, to.z);
            m.setDeltaMovement(Vec3.ZERO);
            m.setNoAi(true);
            if (ready()) guarded("walk", there);
        });
    }

    @Override public void hangTv(BlockPos low, Direction f, int width, int height) {
        Direction right = f.getCounterClockWise(), back = f.getOpposite(); // right as seen from the room
        Block tv = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("vista", "television"));
        for (int i = 0; i < width; i++) for (int y = 0; y < height; y++) {
            BlockPos p = low.relative(right, i).above(y);
            if (tv == Blocks.AIR) {
                level().setBlock(p, Blocks.BLACK_CONCRETE.defaultBlockState(), FLAGS);
                continue;
            }
            String col = i == 0 ? "left" : i == width - 1 ? "right" : "", row = y == 0 ? "bottom" : y == height - 1 ? "top" : "", join;
            if (width == 1 && height == 1) join = "single";
            else if (height == 1) join = "h_" + (col.isEmpty() ? "middle" : col);
            else if (width == 1) join = "v_" + (row.isEmpty() ? "middle" : row);
            else join = row.isEmpty() ? col.isEmpty() ? "center" : col : col.isEmpty() ? row : row + "_" + col;
            level().setBlock(p, with(with(tv.defaultBlockState(), "facing", f.getName()), "connection", join), FLAGS); // no power: a dark screen, only the list on it
        }
        level().setBlock(low.relative(right, width / 2).above(height / 2).relative(back), Blocks.RAW_GOLD_BLOCK.defaultBlockState(), FLAGS); // the sign for "market" (ArenaTvClient)
        if (level().getBlockEntity(low) instanceof BlockEntity be) {
            CompoundTag t = be.saveWithFullMetadata(level().registryAccess());
            t.putInt("ConnectionWidth", width);
            t.putInt("ConnectionHeight", height);
            be.loadWithComponents(t, level().registryAccess());
            be.setChanged();
            level().sendBlockUpdated(low, be.getBlockState(), be.getBlockState(), 2);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState with(BlockState s, String name, String value) {
        Property p = s.getBlock().getStateDefinition().getProperty(name);
        if (p == null) return s;
        var v = p.getValue(value);
        return v.isPresent() ? (BlockState) s.setValue(p, (Comparable) v.get()) : s;
    }

    @Override public void keepLoaded(BlockPos a, BlockPos b, boolean on) {
        for (int x = Math.min(a.getX(), b.getX()) >> 4; x <= Math.max(a.getX(), b.getX()) >> 4; x++) for (int z = Math.min(a.getZ(), b.getZ()) >> 4; z <= Math.max(a.getZ(), b.getZ()) >> 4; z++) {
            long at = net.minecraft.world.level.ChunkPos.asLong(x, z);
            if (on ? level().setChunkForced(x, z, true) : forced.contains(at)) { // only what nobody else kept loaded is let go again
                if (on) forced.add(at);
                else {
                    level().setChunkForced(x, z, false);
                    forced.remove(at);
                }
            }
        }
    }

    @Override public void news(String text) { /* the real one asks the word filter first */ match.market.news(null, true, text); }

    @Override public void log(String text) { ClayArena.LOGGER.info("Clay Arena shop: {}", text); }
}
