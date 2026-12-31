package com.clayarena;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Who is in the shop. Soldiers go there by themselves after a trade, and no text anywhere says so. Only bodies: what they own, sell and buy is the Market's. Kept in memory only. */
final class Rooms {
    private static final String TAG = "clayarena_shop", SHOP = "\uD83D\uDEAA", ARENA = "\uD83C\uDFDF";
    private static final long QUIET = 10 * 60_000, STAY = 90_000, AGAIN = 5_000;

    private enum Stage { LEAVING, COMING, HERE, GOING }

    /** One trip. Everything planned for it asks first if it is still the one that counts. */
    private static final class Trip {
        final Viewers.Viewer v;
        final int place;
        Stage stage = Stage.LEAVING;
        Mob body;
        boolean back;
        /** Came because of a trade: walks home then. 0 = came by "!visit". */
        long until;
        final long began = System.currentTimeMillis();

        Trip(Viewers.Viewer v, int place) {
            this.v = v;
            this.place = place;
        }
    }

    private final RoomHost host;
    private final ShopHall hall;
    private final Map<String, Trip> trips = new LinkedHashMap<>();
    private final Map<String, Long> asked = new HashMap<>();
    private boolean open, loaded = true; // (the hall loads itself while it looks and builds)
    private long ticks;

    Rooms(RoomHost host) {
        this.host = host;
        hall = new ShopHall(host);
    }

    ShopHall hall() { return hall; }

    void tick() {
        ticks++;
        if (!hall.step()) return;
        if (!hall.stands()) return;
        boolean needed = open || !trips.isEmpty();
        if (needed != loaded) host.keepLoaded(hall.low(), hall.high(), loaded = needed);
        if (ticks % 20 == 0) for (Trip t : new ArrayList<>(trips.values())) {
            if (t.stage == Stage.LEAVING) continue; // the arena still has its body
            if (t.body == null || t.body.isRemoved() || !t.body.isAlive()) done(t);
            else if (t.stage == Stage.HERE && t.until > 0 && System.currentTimeMillis() > t.until) goHome(t);
            else if (t.stage == Stage.HERE && System.currentTimeMillis() - Math.max(t.v.lastSeen, t.began) > QUIET) goHome(t);
        }
        if (loaded && ticks % 100 == 0) sweep();
        if (ticks % 6000 == 0) asked.values().removeIf(at -> System.currentTimeMillis() - at > AGAIN);
    }

    /** Bodies a crash left behind. */
    private void sweep() {
        AABB box = new AABB(Vec3.atLowerCornerOf(hall.low()), Vec3.atLowerCornerOf(hall.high()).add(1, 1, 1)).inflate(2);
        for (Entity e : host.level().getEntities((Entity) null, box, e -> e.getTags().contains(TAG))) {
            boolean known = false;
            for (Trip t : trips.values()) known |= t.body == e;
            if (!known) e.discard();
        }
    }

    // ---- the chat -------------------------------------------------------------------------------------------------

    boolean chat(Viewers.Viewer v, String text) {
        String s = text.replace("\uFE0F", "").strip().toLowerCase(Locale.ROOT);
        boolean shop = s.equals("!visit") || s.equals(SHOP), home = s.equals("!arena") || s.equals(ARENA);
        if (!shop && !home) return false;
        long now = System.currentTimeMillis();
        if (now - asked.getOrDefault(v.id, 0L) < AGAIN) return true;
        asked.put(v.id, now);
        if (shop) come(v, 0);
        else {
            Trip t = trips.get(v.id);
            if (t != null) goHome(t);
        }
        return true;
    }

    /** It sold or bought something, wherever that was asked for: off to the shop for a while. */
    void errand(Viewers.Viewer v) { come(v, System.currentTimeMillis() + STAY); }

    /** Whoever can't go now doesn't, and nothing says why. */
    private void come(Viewers.Viewer v, long until) {
        Trip old = trips.get(v.id);
        if (old != null) {
            if (until == 0) old.back = false; // "!arena" and then "!visit" while it was still coming in: it stays
            if (until == 0 || old.until > 0) old.until = until;
            return;
        }
        if (!open || !hall.stands() || host.whyNot(v) != null) return;
        int place = free();
        if (place < 0) return;
        Trip t = new Trip(v, place);
        t.until = until;
        trips.put(v.id, t); // first: from here on it is away
        host.leaveArena(v, () -> arrive(t));
    }

    private int free() {
        boolean[] taken = new boolean[ShopHall.PLACES];
        for (Trip t : trips.values()) taken[t.place] = true;
        for (int i = 0; i < taken.length; i++) if (!taken[i]) return i;
        return -1;
    }

    // ---- one trip -------------------------------------------------------------------------------------------------

    private boolean on(Trip t, Stage s) { return trips.get(t.v.id) == t && t.stage == s; }

    private void arrive(Trip t) {
        if (!on(t, Stage.LEAVING)) return;
        if (t.back || !open) {
            done(t);
            return;
        }
        t.stage = Stage.COMING;
        t.body = host.spawn(t.v, hall.outside(), 90);
        t.body.addTag(TAG);
        host.walk(t.body, hall.door(), () -> {
            if (on(t, Stage.COMING)) host.walk(t.body, hall.place(t.place), () -> {
                if (!on(t, Stage.COMING)) return;
                t.stage = Stage.HERE;
                if (t.until > 0) t.until = Math.max(t.until, System.currentTimeMillis() + STAY / 2); // the way was long: still a look round
                t.body.setYRot(0); // to the camera
                t.body.setYBodyRot(0);
                t.body.setYHeadRot(0);
                if (t.back) goHome(t);
            });
        });
    }

    private void goHome(Trip t) {
        if (t.stage == Stage.LEAVING || t.stage == Stage.COMING) t.back = true; // comes in first
        if (t.stage != Stage.HERE) return;
        t.stage = Stage.GOING;
        host.walk(t.body, hall.door(), () -> {
            if (on(t, Stage.GOING)) host.walk(t.body, hall.outside(), () -> { if (on(t, Stage.GOING)) done(t); });
        });
    }

    /** The end of a trip: its body here goes, and it takes a seat in the arena. */
    private void done(Trip t) {
        if (!trips.remove(t.v.id, t)) return;
        if (t.body != null) t.body.discard();
        host.enterArena(t.v);
    }

    // ---- what the arena asks ------------------------------------------------------------------------------------

    boolean away(Viewers.Viewer v) { return trips.containsKey(v.id); }

    Mob soldier(Viewers.Viewer v) {
        Trip t = trips.get(v.id);
        return t == null ? null : t.body;
    }

    void callHome(Viewers.Viewer v) {
        Trip t = trips.remove(v.id);
        if (t != null && t.body != null) t.body.discard();
    }

    void allHome() {
        for (Trip t : new ArrayList<>(trips.values())) callHome(t.v);
    }

    void open(boolean yes) {
        open = yes;
        if (!yes) for (Trip t : new ArrayList<>(trips.values())) goHome(t);
    }

    boolean isOpen() { return open && hall.stands(); }

    String status() {
        int here = 0;
        for (Trip t : trips.values()) if (t.stage == Stage.HERE) here++;
        return (isOpen() ? "open" : open ? "being built" : "closed") + ", " + here + " in, " + (trips.size() - here) + " on the way";
    }
}
