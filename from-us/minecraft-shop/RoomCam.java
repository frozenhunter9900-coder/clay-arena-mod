package com.clayarena;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A crew member's game films the shop from one fixed spot (first version, never compiled). After a lost connection it films on. */
final class RoomCam {
    /** Where they were before, and how they played. */
    private record Before(ServerLevel level, Vec3 at, float yaw, float pitch, GameType mode) {}

    private final RoomHost host;
    private final ShopHall hall;
    private final Map<UUID, Before> filming = new HashMap<>();
    private long ticks;

    RoomCam(RoomHost host, ShopHall hall) {
        this.host = host;
        this.hall = hall;
    }

    String command(ServerPlayer p, String room) {
        if (room.equals("shop")) {
            if (!hall.stands()) return "The shop's hall isn't there yet";
            filming.putIfAbsent(p.getUUID(), new Before(p.serverLevel(), p.position(), p.getYRot(), p.getXRot(), p.gameMode.getGameModeForPlayer()));
            aim(p);
            return "You film the shop now. F1 hides everything over the picture. /roomcam off brings you back";
        }
        if (!room.equals("off")) return "/roomcam shop or /roomcam off";
        Before b = filming.remove(p.getUUID());
        if (b == null) return "You are not filming";
        p.setCamera(p);
        p.teleportTo(b.level, b.at.x, b.at.y, b.at.z, b.yaw, b.pitch);
        p.setGameMode(b.mode);
        return "You are back";
    }

    private void aim(ServerPlayer p) {
        if (p.gameMode.getGameModeForPlayer() != GameType.SPECTATOR) p.setGameMode(GameType.SPECTATOR);
        p.setCamera(p);
        Vec3 at = hall.camera();
        double feet = at.y - p.getEyeHeight(); // the picture is at the eyes
        p.teleportTo(host.level(), at.x, feet, at.z, ShopHall.CAMERA_YAW, ShopHall.CAMERA_PITCH);
    }

    void tick() {
        if (++ticks % 20 != 0 || filming.isEmpty()) return;
        Vec3 at = hall.camera();
        for (ServerPlayer p : host.level().getServer().getPlayerList().getPlayers()) {
            if (!filming.containsKey(p.getUUID())) continue;
            boolean turned = Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot() - ShopHall.CAMERA_YAW)) > 0.5 || Math.abs(p.getXRot() - ShopHall.CAMERA_PITCH) > 0.5;
            if (p.serverLevel() != host.level() || turned || p.gameMode.getGameModeForPlayer() != GameType.SPECTATOR || p.getEyePosition().distanceTo(at) > 0.05) aim(p);
        }
    }

    boolean films(ServerPlayer p) { return filming.containsKey(p.getUUID()); }

    void left(ServerPlayer p) { } // still filming when they come back
}
