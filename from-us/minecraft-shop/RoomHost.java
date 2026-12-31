package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** What the game gives the rooms outside the arena (the shop). Done by {@link MatchRooms}. */
interface RoomHost {
    /** The world everything stands in. */
    ServerLevel level();

    /** The block in the middle of the shop's floor (the floor block itself). */
    BlockPos shopMiddle();

    /** Why this soldier can't leave the arena now. */
    enum No { FIGHT, BIG_MODE, NOT_HERE }

    /** null = it may go. */
    No whyNot(Viewers.Viewer v);

    /** Its soldier walks out of the arena, then "gone" runs, once. away(v) has to be true before. If it is called to a fight on the way, "gone" never runs, and callHome(v) comes instead. */
    void leaveArena(Viewers.Viewer v, Runnable gone);

    /** It is in the arena again and takes a seat. Its body in the room is gone and away(v) is false before. */
    void enterArena(Viewers.Viewer v);

    /** A body for this viewer's soldier. Only for somebody whose body in the arena is gone. */
    Mob spawn(Viewers.Viewer v, Vec3 at, float yaw);

    /** Lets a body from spawn walk there. "there" runs once when it has arrived, never if the body is gone. */
    void walk(Mob soldier, Vec3 to, Runnable there);

    /** Hangs a TV that shows what is for sale. lowerLeft as somebody in front of it sees it, facing the side its picture is on. */
    void hangTv(BlockPos lowerLeft, Direction facing, int width, int height);

    /** Keeps the chunks from corner to corner loaded, or lets them go. */
    void keepLoaded(BlockPos from, BlockPos to, boolean on);

    /** A line for everybody on the shop's TV. */
    void news(String text);

    /** A line for the server's log. */
    void log(String text);
}
