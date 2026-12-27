package dev.kizuna.meridian.story.fabric;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** 三座客栈的看样片（-PstoryInnFilm=true）：每座先绕外头一圈，再从正门走到座位环顾、出后门看院子、看地窖，末了看夜景。 */
final class InnFilm {
    /** 一帧：哪一处、几点、站哪、看哪。 */
    record Shot(String set, int time, Vec3 eye, Vec3 look) { }

    static final String RING = "ring";
    static final String CACHE = "cache";
    private static final int NOON = 6000;
    private static final int NIGHT = 15000;
    private static final int ORBIT = 72;
    private static final int LEG = 14;
    private static final int TURN = 36;
    private static final int CELLAR_TURN = 16;
    private static final int NIGHT_ARC = 20;
    private static final double EYE = 1.6;

    private InnFilm() { }

    /** 传送给的是脚下，眼睛在上面这么高。 */
    static Vec3 feet(Vec3 eye) {
        return eye.subtract(0, EYE, 0);
    }

    static RoadInns.Site place(ServerPlayer player, BlockPos column, RoadInns.Layout layout) {
        var site = new InnScene(player, column, layout).site;
        player.setGameMode(GameType.SPECTATOR);
        return site;
    }

    static List<Shot> shots(RoadInns.Site site) {
        var layout = site.layout();
        String set = layout.variant();
        var out = new ArrayList<Shot>();
        var base = Vec3.atLowerCornerOf(site.origin());
        var center = base.add(layout.width() / 2.0, layout.ground() + 4, layout.depth() / 2.0);
        double radius = Math.max(layout.width(), layout.depth()) * 0.5 + 14;
        // 从正门（+Z）起绕一圈。
        for (int i = 0; i < ORBIT; i++) {
            double angle = Math.PI / 2 + Math.TAU * i / ORBIT;
            out.add(new Shot(set, NOON, center.add(radius * Math.cos(angle), 7, radius * Math.sin(angle)), center));
        }
        var step = eye(site, RoadInns.ENTRANCE_STEP).add(0, 1, 5);
        var door = eye(site, RoadInns.FRONT_DOOR);
        var seat = eye(site, RoadInns.SEAT);
        var back = eye(site, RoadInns.BACK_DOOR);
        var yard = eye(site, RoadInns.YARD);
        walk(out, set, step, door, eye(site, RoadInns.KEEPER));
        walk(out, set, door, seat, eye(site, RoadInns.KEEPER));
        turn(out, set, seat, eye(site, RoadInns.KEEPER), TURN);
        walk(out, set, seat, back, yard);
        walk(out, set, back, yard, eye(site, RoadInns.SHED_DOOR));
        turn(out, set, yard, eye(site, RoadInns.SHED_DOOR), TURN);
        var cellar = eye(site, RoadInns.PACKS.getLast()).add(0, 1, 0);
        turn(out, set, cellar, eye(site, RoadInns.PACKS.getFirst()).subtract(0, EYE, 0), CELLAR_TURN);
        for (int i = 0; i < NIGHT_ARC; i++) {
            double angle = Math.PI / 2 - 0.6 + 1.2 * i / NIGHT_ARC;
            out.add(new Shot(set, NIGHT, center.add(radius * Math.cos(angle), 3, radius * Math.sin(angle)), center));
        }
        return out;
    }

    /** 木擂：七个人都在站位上，绕一圈，再从看客的高度走近，看庄家签桌、押注的、发赏人，上台看一眼，末了看夜里的灯。 */
    static List<Shot> ring(BlockPos center) {
        var out = new ArrayList<Shot>();
        var base = Vec3.atBottomCenterOf(center);
        var middle = base.add(0, 2, 0);
        orbit(out, RING, NOON, middle, new Arc(17, 6, Math.PI / 2, Math.TAU, ORBIT));
        walk(out, RING, base.add(0, EYE, 16), base.add(0, EYE, 11), middle);
        // 签桌、庄家和押注的在东侧，发赏人在西侧：都从场外斜着看，不贴墙。
        walk(out, RING, base.add(13, EYE + 1, 6), base.add(11, EYE + 1, 4), base.add(6, 1, 0));
        walk(out, RING, base.add(-13, EYE + 1, 6), base.add(-11, EYE + 1, 5), base.add(-6, 1, 0));
        walk(out, RING, base.add(3, 3 + EYE, 3), base.add(1, 3 + EYE, 3), base.add(-2, 2, -1));
        orbit(out, RING, NIGHT, middle, new Arc(15, 3, Math.PI / 2 - 0.6, 1.2, NIGHT_ARC));
        return out;
    }

    /** 藏货处：先从来路走近，再绕一圈，贴近看包袱和旁边的桶，末了看夜里那盏灯。 */
    static List<Shot> cache(BlockPos origin) {
        var out = new ArrayList<Shot>();
        var base = Vec3.atLowerCornerOf(origin);
        var middle = base.add(RoadInns.CACHE_SIZE / 2.0, 1.5, RoadInns.CACHE_SIZE / 2.0);
        var bundle = Vec3.atCenterOf(origin.offset(RoadInns.BUNDLE));
        var way = Vec3.atBottomCenterOf(origin.offset(RoadInns.APPROACH)).add(0, EYE, 0);
        walk(out, CACHE, way.add(0, 1, 9), way.add(0, 0, 1), bundle);
        orbit(out, CACHE, NOON, middle, new Arc(8, 4, Math.PI / 2, Math.TAU, ORBIT));
        walk(out, CACHE, way, Vec3.atBottomCenterOf(origin.offset(RoadInns.STAND)).add(0, EYE, 1), bundle);
        orbit(out, CACHE, NIGHT, middle, new Arc(8, 3, Math.PI / 2 - 0.6, 1.2, NIGHT_ARC));
        return out;
    }

    /** 绕着看：半径、镜头比看的那点高多少、起始角、转过多少、几帧。 */
    private record Arc(double radius, double rise, double from, double sweep, int frames) { }

    private static void orbit(List<Shot> out, String set, int time, Vec3 middle, Arc arc) {
        for (int i = 0; i < arc.frames(); i++) {
            double angle = arc.from() + arc.sweep() * i / arc.frames();
            out.add(new Shot(set, time, middle.add(arc.radius() * Math.cos(angle), arc.rise(),
                    arc.radius() * Math.sin(angle)), middle));
        }
    }

    private static Vec3 eye(RoadInns.Site site, BlockPos anchor) {
        return Vec3.atBottomCenterOf(site.at(anchor)).add(0, EYE, 0);
    }

    private static void walk(List<Shot> out, String set, Vec3 from, Vec3 to, Vec3 look) {
        for (int i = 0; i < LEG; i++) {
            out.add(new Shot(set, NOON, from.lerp(to, (double) i / LEG), look));
        }
    }

    /** 原地转一圈，从看着 look 开始。 */
    private static void turn(List<Shot> out, String set, Vec3 eye, Vec3 look, int frames) {
        var way = look.subtract(eye);
        double start = Math.atan2(way.z, way.x);
        for (int i = 0; i < frames; i++) {
            double angle = start + Math.TAU * i / frames;
            out.add(new Shot(set, NOON, eye, eye.add(4 * Math.cos(angle), -0.6, 4 * Math.sin(angle))));
        }
    }
}
