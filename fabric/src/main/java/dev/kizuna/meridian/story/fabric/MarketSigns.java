package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.sounds.MeridianSounds;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Site;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 鬼市指路（新玩家走查 K11）。没有系统提示，三样都在世界里：
 * <ul>
 *   <li>灯：子夜到天亮，登记过、香案还在的庙，前庭上空悬一点幽蓝鬼火，慢慢上下浮，远处看得见；白天收掉。
 *       灯是世上的东西，谁都看得见，被赶出鬼市的人也看得见，只是走近了不给他开市（照旧按 {@link Site#banned()}）。</li>
 *   <li>钟：开市那一刻在前庭响一声低沉的钟。</li>
 *   <li>传闻：白天到黄昏，玩家在村里时，近旁一个村民隔几天说一句；货郎（原版流浪商人）夜里走近时说一句。
 *       没庙时说子夜走野路会碰上，有庙时说出大致方位，被赶出去的人听到的是另一套。</li>
 * </ul>
 */
final class MarketSigns {
    static final String LAMP_TAG = "meridian_story.midnight_lamp";
    private static final String PREFIX = MidnightMarket.KEY;
    private static final String[] DIRECTIONS =
            {"south", "southwest", "west", "northwest", "north", "northeast", "east", "southeast"};
    private static final int VOICES = 4;
    private static final int LAMP_HEIGHT = 10;
    private static final int LEGACY_LAMP_HEIGHT = 6;
    private static final double DRIFT = 0.45;
    private static final int DRIFT_TICKS = 60;
    private static final float VIEW_RANGE = 2.5F;
    private static final int LAMP_LIGHT = 11;
    private static final float LAMP_SCALE = 2.0F;
    private static final int DUSK = 13_000;
    private static final long RUMOR_EVERY = 3L * MidnightMarket.DAY;
    private static final double LISTENER = 6.0;

    /** 一个手势和它的长短（刻，照 PA 剪辑）。 */
    record Act(String gesture, int ticks) { }

    /** 四种口气各一个开口手势，和台词的第几条对上：絮叨的老妇、粗声的庄稼汉、嘴快的半大孩子、胆小压着嗓子的人。 */
    static final List<Act> VILLAGER_OPENINGS = List.of(new Act("rumor_fret", 70), new Act("rumor_sweep", 52),
            new Act("rumor_eager", 48), new Act("rumor_hush", 64));
    static final Act PEDDLER_OPENING = new Act("peddler_pack", 40);
    /** 开口手势播完到下一个手势之间留的空：村民先得从原来的站姿收回垂手站，开口会晚几刻。 */
    private static final int BREATH = 30;
    /** 转身到站定：原版身子要等头停稳十刻才慢慢跟过去，转满约二十刻。手势一起就锁住朝向，没转定就指会指偏。 */
    private static final int TURN = 24;

    /** 关键一下：指路、耸肩、摆手不肯说。 */
    static Act villagerPoint(Hearsay hearsay) {
        return switch (hearsay) {
            case SEEN -> new Act("rumor_point", 48);
            case UNSEEN -> new Act("rumor_shrug", 40);
            case BARRED -> new Act("rumor_waveoff", 40);
        };
    }

    /** 货郎：拇指往身后一挑、掂着货凑近、咂嘴外推。 */
    static Act peddlerPoint(Hearsay hearsay) {
        return switch (hearsay) {
            case SEEN -> new Act("peddler_thumb", 32);
            case UNSEEN -> new Act("peddler_lean", 60);
            case BARRED -> new Act("peddler_tut", 36);
        };
    }

    /** 货郎每夜对同一人只说一次：玩家 → 货郎 → 第几夜。 */
    private final Map<UUID, Map<UUID, Long>> peddlers = new HashMap<>();

    // ---------- 灯 ----------

    static boolean lit(long clock) {
        return Math.floorMod(clock, MidnightMarket.DAY) >= MidnightMarket.MIDNIGHT;
    }

    static BlockPos lampAt(Site site) {
        return site.yard().above(site.layout().legacy() ? LEGACY_LAMP_HEIGHT : LAMP_HEIGHT);
    }

    /** 随庙市每秒一轮（StoryFabric）对一遍：该亮的庙挂上一盏，不该亮的收掉；鬼火每三秒换一次高低（同一位置重设不发包），客户端自己补间。 */
    static void lamps(ServerLevel level, Iterable<Site> sites) {
        long clock = level.getOverworldClockTime();
        boolean night = lit(clock);
        for (var site : sites) {
            var at = lampAt(site);
            if (!level.isLoaded(at)) {
                continue;
            }
            var lamps = lamps(level, at);
            boolean wanted = night && TempleMarkets.intact(level, site);
            if (!wanted) {
                lamps.forEach(lamp -> lamp.discard());
                continue;
            }
            if (lamps.isEmpty()) {
                spawn(level, at).ifPresent(lamps::add);
            }
            for (int i = 1; i < lamps.size(); i++) {
                lamps.get(i).discard();
            }
            if (!lamps.isEmpty()) {
                double lift = Math.floorMod(clock / DRIFT_TICKS, 2) == 0 ? DRIFT : 0.0;
                lamps.getFirst().setPos(at.getX() + 0.5, at.getY() + lift, at.getZ() + 0.5);
            }
        }
    }

    static List<Display.BlockDisplay> lamps(ServerLevel level, BlockPos at) {
        return new java.util.ArrayList<>(level.getEntitiesOfClass(Display.BlockDisplay.class, new AABB(at).inflate(2),
                lamp -> lamp.entityTags().contains(LAMP_TAG)));
    }

    private static Optional<Display.BlockDisplay> spawn(ServerLevel level, BlockPos at) {
        var tag = new CompoundTag();
        tag.put("block_state", NbtUtils.writeBlockState(Blocks.SOUL_LANTERN.defaultBlockState()
                .setValue(LanternBlock.HANGING, true)));
        var brightness = new CompoundTag();
        brightness.putInt("block", LAMP_LIGHT);
        brightness.putInt("sky", 0);
        tag.put(Display.TAG_BRIGHTNESS, brightness);
        tag.putFloat(Display.TAG_VIEW_RANGE, VIEW_RANGE);
        tag.putInt(Display.TAG_POS_ROT_INTERPOLATION_DURATION, DRIFT_TICKS);
        var transformation = new CompoundTag();
        // 放大一倍：原大的灯笼在八十格外只剩三四个像素，远远望去要认得出是庙上一盏鬼火。
        transformation.put("translation", floats(-LAMP_SCALE / 2, 0.0F, -LAMP_SCALE / 2));
        transformation.put("left_rotation", floats(0.0F, 0.0F, 0.0F, 1.0F));
        transformation.put("scale", floats(LAMP_SCALE, LAMP_SCALE, LAMP_SCALE));
        transformation.put("right_rotation", floats(0.0F, 0.0F, 0.0F, 1.0F));
        tag.put(Display.TAG_TRANSFORMATION, transformation);
        var lamp = EntityTypes.BLOCK_DISPLAY.create(level, EntitySpawnReason.EVENT);
        if (lamp == null) {
            return Optional.empty();
        }
        lamp.load(TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), tag));
        lamp.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        lamp.addTag(LAMP_TAG);
        return level.addFreshEntity(lamp) ? Optional.of(lamp) : Optional.empty();
    }

    private static ListTag floats(float... values) {
        var list = new ListTag();
        for (float value : values) {
            list.add(FloatTag.valueOf(value));
        }
        return list;
    }

    /** 开市那一刻，前庭近处听得见一声低沉的钟。 */
    static void chime(ServerLevel level, Site site) {
        level.playSound(null, site.yard(), MeridianSounds.get("town.bell.temple"), SoundSource.AMBIENT, 1.6F, 1);
    }

    // ---------- 传闻 ----------

    /** Humanoid 请来的来客都带这个标签（那边的常量不公开）。 */
    private static final String VISITOR = "meridian_humanoid.visitor";

    /** 寻常村民、货郎才传闻：剧情人物（算命人、摊主、路人）也是村民或流浪商人的身子，不能替人说这句、也不能被转过身去。 */
    private static boolean ordinary(Mob mob) {
        return !cast(mob);
    }

    /** 剧情人物：请来的来客，或穿专属皮肤的。 */
    static boolean cast(Mob mob) {
        return mob.entityTags().contains(VISITOR) || mob.entityTags().contains(StoryPoses.PLAYER_SKELETON);
    }

    /** 等庙建成最多等多久（刻）。 */
    static final int TEMPLE_WAIT = 60 * 20;
    /** 谁从哪一刻起在等庙建成。 */
    private static final Map<UUID, Long> AWAITING = new HashMap<>();

    enum Hearsay { UNSEEN, SEEN, BARRED }

    /** @param paces 庙离这儿大约多少步；说不出方位时为空 */
    record Word(Hearsay hearsay, Optional<String> direction, Optional<String> paces) {
        Component line(String speaker, int voice) {
            String key = PREFIX + speaker + "." + hearsay.name().toLowerCase(java.util.Locale.ROOT) + "." + (voice + 1);
            var line = direction.map(d -> Component.translatable(key,
                    Component.translatable(PREFIX + "rumor.dir." + d))).orElseGet(() -> Component.translatable(key));
            paces.ifPresent(far -> line.append(Component.translatable(PREFIX + "rumor.paces", far)));
            return line;
        }
    }

    /** 这名玩家此地能听到哪一种：附近没庙、有庙（带方位），或被那座庙赶出去过。 */
    static Word word(ServerPlayer player, TempleMarkets markets) {
        var feet = player.blockPosition();
        var site = markets.nearby(feet).map(markets::site);
        if (site.isEmpty()) {
            return new Word(Hearsay.UNSEEN, Optional.empty(), Optional.empty());
        }
        if (site.get().banned().contains(player.getUUID())) {
            return new Word(Hearsay.BARRED, Optional.empty(), Optional.empty());
        }
        return new Word(Hearsay.SEEN, Optional.of(direction(feet, site.get().yard())),
                Optional.of(JianghuPlan.paces(feet, site.get().yard())));
    }

    /** 八方位：北是 -Z，东是 +X。 */
    static String direction(BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double yaw = Math.toDegrees(Math.atan2(-dx, dz));
        int sector = Math.floorMod((int) Math.round(yaw / 45.0), DIRECTIONS.length);
        return DIRECTIONS[sector];
    }

    static int voice(UUID speaker, long salt) {
        return (int) Math.floorMod(speaker.getMostSignificantBits() ^ speaker.getLeastSignificantBits() ^ salt, VOICES);
    }

    /**
     * 随玩家每秒一轮：白天到黄昏，玩家在村里，近旁有个醒着的成年村民看得见他，距上回听到传闻已过三日，就让这个村民说一句。
     * 同一个村民口气固定（按他的 UUID 选第几条），不同村民各有各的腔。返回说了没有，交给调用方记日子。
     */
    static boolean rumor(ServerPlayer player, TempleMarkets markets, long now, long lastHeard) {
        var level = player.level();
        long clock = level.getOverworldClockTime();
        if (Math.floorMod(clock, MidnightMarket.DAY) >= DUSK
                || (lastHeard != 0 && now - lastHeard < RUMOR_EVERY) || !level.isVillage(player.blockPosition())) {
            return false;
        }
        var teller = level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(LISTENER),
                        villager -> ordinary(villager) && !villager.isBaby() && !villager.isSleeping() && villager.hasLineOfSight(player))
                .stream().min(java.util.Comparator.comparingDouble(player::distanceToSqr));
        if (teller.isEmpty()) {
            return false;
        }
        var villager = teller.get();
        var word = word(player, markets);
        if (word.hearsay() == Hearsay.UNSEEN && awaitTemple(player)) {
            return false;
        }
        int voice = voice(villager.getUUID(), 0);
        say(villager, player, word.line("rumor", voice));
        act(villager, player, VILLAGER_OPENINGS.get(voice), villagerPoint(word.hearsay()),
                yard(player, markets, word).map(yard -> yard.subtract(villager.position())));
        return true;
    }

    /**
     * 附近还没有庙，传闻就说不出往哪边：先在视距外的新地上起一座，建成了再说；等过 {@link #TEMPLE_WAIT} 还没成
     * （四周没有合适的新地）就照旧说那句不带方位的。返回还要不要等。
     */
    private static boolean awaitTemple(ServerPlayer player) {
        long now = player.level().getGameTime();
        long since = AWAITING.computeIfAbsent(player.getUUID(), id -> now);
        if (now - since >= TEMPLE_WAIT) {
            return false;
        }
        FateSites.placeTemple(player);
        return true;
    }

    /** 夜里（黄昏以后）货郎走近到六格内，每夜对同一人说一次；四条按夜轮着换心情。 */
    void peddler(ServerPlayer player, TempleMarkets markets) {
        var level = player.level();
        long clock = level.getOverworldClockTime();
        if (Math.floorMod(clock, MidnightMarket.DAY) < DUSK) {
            return;
        }
        long night = Math.floorDiv(clock - DUSK, MidnightMarket.DAY);
        var heard = peddlers.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
        heard.values().removeIf(at -> at != night);
        level.getEntitiesOfClass(WanderingTrader.class, player.getBoundingBox().inflate(LISTENER),
                        trader -> ordinary(trader) && trader.hasLineOfSight(player) && !heard.containsKey(trader.getUUID()))
                .stream().min(java.util.Comparator.comparingDouble(player::distanceToSqr)).ifPresent(trader -> {
                    heard.put(trader.getUUID(), night);
                    var word = word(player, markets);
                    say(trader, player, word.line("peddler", voice(trader.getUUID(), night)));
                    // 拇指是往身后挑的：背对着庙，挑的才是庙那边。
                    act(trader, player, PEDDLER_OPENING, peddlerPoint(word.hearsay()),
                            yard(player, markets, word).map(yard -> trader.position().subtract(yard)));
                });
    }

    void forget(UUID player) {
        peddlers.remove(player);
        AWAITING.remove(player);
    }

    private static Optional<Vec3> yard(ServerPlayer player, TempleMarkets markets, Word word) {
        return word.hearsay() != Hearsay.SEEN ? Optional.empty() : markets.nearby(player.blockPosition())
                .map(markets::site).map(site -> Vec3.atBottomCenterOf(site.yard()));
    }

    /** 朝着人开口比一个手势，接着是关键一下；有方位的先转过去（heading 是要面朝的方向），做完转回来。 */
    private static void act(Mob speaker, ServerPlayer player, Act opening, Act point, Optional<Vec3> heading) {
        // 正对着别人比到一半的只说话：再排一套会和前一套叠着播，转身落在上一个手势里被锁住。
        if (StoryPoses.busy(speaker)) {
            return;
        }
        StoryPoses.face(speaker, player.position());
        StoryPoses.gesture(speaker, opening.gesture());
        int next = opening.ticks() + BREATH;
        if (heading.isPresent()) {
            StoryPoses.cueTurn(speaker, next, speaker.position().add(heading.get()));
            next += TURN;
        }
        StoryPoses.cue(speaker, point.gesture(), next);
        StoryPoses.cueTurn(speaker, next + point.ticks() + BREATH, player.position());
    }

    private static void say(Mob speaker, ServerPlayer player, Component line) {
        speaker.getLookControl().setLookAt(player);
        HumanoidSpeech.SPOKE.invoker().spoke(speaker, player, line);
    }
}
