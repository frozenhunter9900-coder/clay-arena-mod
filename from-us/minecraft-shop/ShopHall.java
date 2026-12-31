package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * The shop's hall (first version, never compiled). Measured from the middle block of its floor: x east, y up, z south.
 * The large TV on the north wall, a counter in front of it, an aisle from the door in the east wall, four rows of places, the camera at the south wall.
 */
final class ShopHall {
    private static final int WIDE = 8, DEEP = 6, HIGH = 8; // the walls; inside 15 x 11 x 7
    private static final int DOOR_Z = -2, COUNTER_Z = -3, OUTSIDE = 11;
    private static final int TV_WIDE = 9, TV_HIGH = 5, TV_LOW = 3;
    private static final int A_TICK = 400;
    private static final double[] ROWS = {-0.8, 0.2, 1.2, 2.2};
    static final int PLACES = 40;
    /** In the middle of the floor once everything stands. */
    private static final Block DONE = Blocks.PURPLE_GLAZED_TERRACOTTA;

    private final RoomHost host;
    private BlockPos c;
    private int at = -1;
    private boolean stands;
    private String problem;

    ShopHall(RoomHost host) { this.host = host; }

    BlockPos middle() { return c != null ? c : (c = host.shopMiddle()); }

    BlockPos low() { return middle().offset(-WIDE, 0, -DEEP); }

    BlockPos high() { return middle().offset(OUTSIDE, HIGH, DEEP); }

    boolean stands() { return stands; }

    String problem() { return problem; }

    /** One piece more. True when there is nothing left to do: it stands, or it can't be built (problem). */
    boolean step() {
        if (stands || problem != null) return true;
        ServerLevel level = host.level();
        int nx = WIDE + OUTSIDE + 1, ny = HIGH + 1, nz = DEEP * 2 + 1, all = nx * ny * nz;
        if (at < 0) {
            host.keepLoaded(low(), high(), true);
            if (level.getBlockState(middle()).is(DONE)) {
                stands = true;
                return true;
            }
            for (int i = 0; i < all; i++) { // empty, or a piece of this hall from before a crash
                BlockPos p = low().offset(i % nx, i / nx % ny, i / nx / ny);
                BlockState is = level.getBlockState(p), wanted = plan(p.getX() - c.getX(), p.getY() - c.getY(), p.getZ() - c.getZ());
                if (is.isAir() || wanted != null && is.is(wanted.getBlock()) || ours(p, is)) continue;
                problem = is.getBlock().getName().getString() + " stands in the way at " + p.toShortString();
                host.log("the hall is not built: " + problem);
                return true;
            }
            at = 0;
            return false;
        }
        for (int n = 0; n < A_TICK && at < all; n++, at++) {
            BlockPos p = low().offset(at % nx, at / nx % ny, at / nx / ny);
            BlockState s = plan(p.getX() - c.getX(), p.getY() - c.getY(), p.getZ() - c.getZ());
            if (s != null) level.setBlock(p, s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        if (at < all) return false;
        host.hangTv(c.offset(-(TV_WIDE / 2), TV_LOW, 1 - DEEP), Direction.SOUTH, TV_WIDE, TV_HIGH);
        level.setBlock(c, DONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        stands = true;
        host.log("the hall stands at " + c.toShortString());
        return true;
    }

    /** The TV and its sign behind it, from a first try that was cut off. */
    private boolean ours(BlockPos p, BlockState is) {
        int x = p.getX() - c.getX(), y = p.getY() - c.getY(), z = p.getZ() - c.getZ();
        return (z == 1 - DEEP || z == -DEEP) && Math.abs(x) <= TV_WIDE / 2 && y >= TV_LOW && y < TV_LOW + TV_HIGH;
    }

    /** The block that belongs there, null = air. */
    private static BlockState plan(int x, int y, int z) {
        if (x > WIDE) return y == 0 && Math.abs(z - DOOR_Z) <= 1 ? Blocks.PURPLE_CONCRETE.defaultBlockState() : null; // in front of the door
        boolean wall = Math.abs(x) == WIDE || Math.abs(z) == DEEP;
        if (y == 0) return (wall ? Blocks.ORANGE_CONCRETE : (x + z & 1) == 0 ? Blocks.PURPLE_CONCRETE : Blocks.BLUE_CONCRETE).defaultBlockState();
        if (y == HIGH) return (!wall && Math.floorMod(x, 3) == 0 && Math.floorMod(z, 3) == 0 ? Blocks.SEA_LANTERN : Blocks.BLUE_CONCRETE).defaultBlockState();
        if (wall) {
            if (x == WIDE && z == DOOR_Z && y <= 2) return null;
            boolean corner = Math.abs(x) == WIDE && Math.abs(z) == DEEP, frame = x == WIDE && Math.abs(z - DOOR_Z) <= 1 && y <= 3;
            return (corner || frame ? Blocks.ORANGE_CONCRETE : y == 1 ? Blocks.PURPLE_CONCRETE : Blocks.BLUE_CONCRETE).defaultBlockState();
        }
        if (z == COUNTER_Z && y == 1 && Math.abs(x) <= 5) return (Math.abs(x) == 5 ? Blocks.SEA_LANTERN : Blocks.ORANGE_CONCRETE).defaultBlockState();
        return null;
    }

    // ---- where to stand --------------------------------------------------------------------------------------------

    private Vec3 spot(double x, double z) { return new Vec3(middle().getX() + 0.5 + x, middle().getY() + 1, middle().getZ() + 0.5 + z); }

    Vec3 outside() { return spot(OUTSIDE - 1, DOOR_Z); }

    Vec3 door() { return spot(WIDE - 1, DOOR_Z); }

    Vec3 place(int i) { return spot(-5.85 + 1.3 * (i % 10), ROWS[i / 10 % ROWS.length]); }

    /** Near the south wall, looking north and a little down: the TV, the counter, everybody and the door. */
    Vec3 camera() { return new Vec3(middle().getX() + 0.5, middle().getY() + 4, middle().getZ() + 0.5 + 5); }

    static final float CAMERA_YAW = 180, CAMERA_PITCH = 12;
}
