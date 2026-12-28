package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import dev.kizuna.meridian.human.server.HumanTechniqueAnimations.GuardMotion;
import dev.kizuna.meridian.human.server.HumanTechniqueAnimations.GuardStyle;
import dev.kizuna.meridian.humanoid.fabric.HumanoidBrain;
import dev.kizuna.meridian.humanoid.fabric.HumanoidDuties;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidRestrictions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTempo;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueState;
import dev.kizuna.meridian.vanilla.fabric.LethalHitVeto;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 占着地方的两位：山寨大头目（刀是流火的只有一座寨子）、寒玉洞里练功的人。放在哪由管建筑的仓定，这里管他们是谁、
 * 怎么打、怎么算输。玩家把他打到 {@link #YIELD}、或者打出要命的一下，他就认输，不会被这一下打死；头目认输时把流火交出来。
 * 头目可以约单挑：一对一，本人先掉到同一条线算输，也不会死；躲在他够不着的地方不下来，这一场不算。练功的人听得见凿冰，响够了才起身。
 * 旁人（野兽、喽啰）打死了他，不算有人赢；下次放人来的是新的一位，流火还在世上没人拿。
 */
public final class DivineGuardians implements LethalHitVeto {
    public enum Kind {
        FORT_CHIEF("fort_chief"), ICE_SITTER("ice_sitter");

        final String key;

        Kind(String key) {
            this.key = key;
        }

        private String tag() {
            return TAG + "." + key;
        }
    }

    static final float YIELD = 0.3F;
    /** 凿冰的动静：第几份肩膀一动、第几份起身；静这么久消一份。 */
    static final int STIR = 1;
    static final int WAKE = 3;
    static final int QUIET = 1200;
    private static final String TAG = "meridian_story.guardian";
    /** 练功的人原来坐在哪、朝哪：后面接格子和朝向，中间一道斜线。 */
    private static final String SEAT = TAG + ".seat.";
    /** 他手里是流火（记在人身上，随存档）。 */
    private static final String EMBER = TAG + ".ember";
    private static final String TEXT = "story.meridian_story.guardian.";
    private static final String DUEL = "fort_duel";
    private static final double REACH = 5;
    /** 单挑走出这么远算不打了。 */
    private static final double WALK_OFF = 24;
    /** 单挑时、练功的人还手时，隔这么久逼上来出一下，按他主手那条手臂此刻的快慢算。 */
    private static final int ENGAGE = 20;
    /** 逼上来的这一下，够不着就再追这么久。 */
    private static final int CHASE = 12;
    /** 挨了一下以后这么久之内再来的一下算紧跟着，格得开；格过一下要缓 {@link #ENGAGE} 刻，按他主手那条手臂此刻的快慢算。 */
    private static final int PRESSED = 30;
    /** 正出着一式、又没人抢攻时，要还的一下最多等这么久；再久就弃了那一式。 */
    private static final int PATIENCE = 30;
    /** 隔着这么远以内，他跨一两步就到。 */
    private static final double STRIDE = 3;
    /** 对手的受击间隔还剩这么多刻以上时，再打一下几乎不掉血（原版的一半）。 */
    private static final int STAGGER = 10;
    /** 来客公用的那一下固定这么轻（困难难度放大以后）；他们自己出手，空着手也比这重。 */
    private static final float GRAZE = 3;
    /** 认输那段动作到第几刻松手（2.02 秒）；应战那段多长（2 秒），做完才动手。 */
    static final int YIELD_RELEASE = 41;
    static final int ACCEPT = 40;
    /** 练功的人：打坐（活计）、头一声肩膀一动、第三声睁眼起身。后两段从打坐起，起身收在平常站姿。 */
    static final String SITTING = "frost_keeper_sit";
    static final String STIRRED = "frost_keeper_stir";
    static final String WOKEN = "frost_keeper_wake";
    /** 从平常站姿抬手起架，起身以后、出手以前过这一段。 */
    private static final String GUARD_UP = "calm_guard_up";
    /** 人形反应给空手的人配的起手，从同一个站姿起、收的不是架势；他用上面那段。 */
    private static final String DRAW_BARE = "gesture_react_draw_bare";
    private static DivineGuardians instance;

    /** 打赢过他的地点：放人的一方给的编号 → 头一个赢的玩家。 */
    private static final class Beaten extends SavedData {
        private static final Codec<Beaten> CODEC = Codec.unboundedMap(Codec.STRING, Codec.STRING)
                .xmap(Beaten::new, beaten -> beaten.sites);
        private static final SavedDataType<Beaten> TYPE = new SavedDataType<>(
                Identifier.parse("meridian_story:guardians"), () -> new Beaten(Map.of()), CODEC, null);
        private final Map<String, String> sites;

        private Beaten(Map<String, String> sites) {
            this.sites = new HashMap<>(sites);
        }

        private static Beaten get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(TYPE);
        }
    }

    private record Noise(int count, long last) { }

    /** from 是动手的时刻，之前他在应战。 */
    private record Duel(UUID player, long from) { }

    /** 练功的人被 player 惊动，正在起身：guard 刻转身起架，fight 刻动手。 */
    private record Rising(UUID player, long guard, long fight) { }

    private final PendingChoices<UUID> offers = new PendingChoices<UUID>().followSpeakers();
    /** 头目 → 和他的这场单挑。 */
    private final Map<UUID, Duel> duels = new HashMap<>();
    /** 练功的人 → 正和他动手的玩家、从哪一刻起。 */
    private final Map<UUID, Duel> pressing = new HashMap<>();
    /** 要还的一下 → 追到哪一刻为止。 */
    private final Map<UUID, Long> closing = new HashMap<>();
    /** 要还的一下 → 从哪一刻起欠着。 */
    private final Map<UUID, Long> owed = new HashMap<>();
    /** 正由 {@link #close} 落这一下。 */
    private boolean landing;
    /** 上一下挨实是哪一刻；格过以后清掉，再挨一下才重新算。 */
    private final Map<UUID, Long> stung = new HashMap<>();
    /** 格过一下以后，哪一刻才格得了下一下。 */
    private final Map<UUID, Long> guardAt = new HashMap<>();
    /** 这一刻挨过打、要看血的：人 → 打他的玩家。 */
    private final Map<UUID, UUID> struck = new HashMap<>();
    private final Map<String, Noise> noises = new HashMap<>();
    private final Map<UUID, Rising> rising = new HashMap<>();
    private final Set<UUID> yielding = new HashSet<>();
    /** 这一刻挨了要命的一下、被拦下来的人：要害先见底时全身的血还高着，不等它掉到线上，当场算输。 */
    private final Set<UUID> spared = new HashSet<>();
    private final StoryBodies bodies = new StoryBodies();

    static DivineGuardians register() {
        instance = new DivineGuardians();
        LethalHitVeto.register(instance);
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !instance.grazes(entity, source, amount) && !instance.parries(entity, source));
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) ->
                instance.hurt(entity, source.getEntity()));
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            // 坐着挨了打，不管谁打的，都不再坐。
            if (is(entity, Kind.ICE_SITTER)) {
                StoryPoses.rise(entity, SITTING);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(instance::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> instance.reset());
        HumanoidReactions.CHANGED.register((mob, phase, attacker) -> {
            if (phase == HumanoidReactions.Phase.RETURNED) {
                instance.returned(mob);
            }
        });
        HumanoidReactions.STRUCK.register((mob, attacker, source) -> instance.yielding.contains(mob.getUUID())
                || instance.dueling(mob, attacker));
        UseEntityCallback.EVENT.register((user, level, hand, entity, hit) -> {
            if (!(entity instanceof Mob mob) || !is(mob, Kind.FORT_CHIEF)) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()) {
                instance.talk(player, mob);
            }
            return InteractionResult.SUCCESS;
        });
        return instance;
    }

    void leave(ServerPlayer player) {
        offers.leave(player);
    }

    private void reset() {
        offers.clear();
        duels.clear();
        pressing.clear();
        closing.clear();
        owed.clear();
        stung.clear();
        guardAt.clear();
        struck.clear();
        noises.clear();
        rising.clear();
        yielding.clear();
        spared.clear();
    }

    private static boolean is(Entity entity, Kind kind) {
        return entity.entityTags().contains(kind.tag());
    }

    // ---- 放人 ----

    /** 同一处同一位永远是同一个 UUID，重复放认回在场的那一个。 */
    static UUID identity(Kind kind, String site) {
        return UUID.nameUUIDFromBytes((TAG + "/" + kind.key + "/" + site).getBytes(StandardCharsets.UTF_8));
    }

    public static Optional<Mob> place(ServerLevel level, Kind kind, String site, BlockPos feet, float yaw,
                                      boolean ember) {
        var form = new HumanoidVisitors.Guest<>(EntityTypes.VINDICATOR, HumanoidTier.TRUE_QI);
        var arrived = HumanoidVisitors.arrive(level, feet, identity(kind, site),
                Component.translatable(TEXT + kind.key + ".name"), form);
        arrived.filter(mob -> !is(mob, kind)).ifPresent(mob -> {
            mob.addTag(kind.tag());
            mob.addTag(TAG + ".site." + site);
            StorySkins.dress(mob, kind.key);
            face(mob, yaw);
            if (kind == Kind.FORT_CHIEF) {
                boolean carries = ember && !StoryDivine.taken(level.getServer(), StoryDivine.FLOWING_EMBER);
                if (carries) {
                    mob.addTag(EMBER);
                }
                wield(mob, carries ? StoryDivine.carried(StoryDivine.FLOWING_EMBER)
                        : new ItemStack(TownSabers.STEEL_SABER));
            }
            if (kind == Kind.ICE_SITTER) {
                StoryPoses.ground(mob, SITTING);
            }
            // 赢过他的地方再放来的，还认得输：挨打只求饶、走开。
            String fighting = kind == Kind.FORT_CHIEF ? StoryReactions.CHAMPION : StoryReactions.RECLUSE;
            StoryReactions.assign(mob, winner(level, site).isEmpty() ? fighting : StoryReactions.KEEPER,
                    TAG + "." + site, feet);
        });
        // 刀交出去的那一下没存上档的：流火已经在别人那里，他手里的换掉。
        arrived.filter(mob -> kind == Kind.FORT_CHIEF && winner(level, site).isPresent() && !StoryHandover.busy(mob)
                && !mob.getMainHandItem().is(TownSabers.STEEL_SABER))
                .ifPresent(mob -> wield(mob, StoryDivine.spare(StoryDivine.FLOWING_EMBER)));
        arrived.filter(mob -> kind == Kind.ICE_SITTER && seatTag(mob).isEmpty())
                .ifPresent(mob -> mob.addTag(SEAT + feet.asLong() + "/" + yaw));
        // 守着地方的人不掂量打不打得过：一比兵器吃亏就想撤，撤的时候连手都不还。输过以后才随他走开。
        arrived.ifPresent(mob -> HumanoidDuties.standGround(mob, winner(level, site).isEmpty()));
        return arrived.map(mob -> mob);
    }

    private static void face(Mob mob, float yaw) {
        mob.setYRot(yaw);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
    }

    private static void wield(Mob mob, ItemStack weapon) {
        mob.setItemSlot(EquipmentSlot.MAINHAND, weapon);
        mob.setDropChance(EquipmentSlot.MAINHAND, 0F);
    }

    /** 头一个在这一处打赢他的玩家；没人赢过为空。 */
    public static Optional<UUID> winner(ServerLevel level, String site) {
        return Optional.ofNullable(Beaten.get(level.getServer()).sites.get(site)).map(UUID::fromString);
    }

    /** 他正和人单挑：喽啰不许插手。 */
    public static boolean dueling(Mob mob) {
        return instance.duels.containsKey(mob.getUUID());
    }

    private boolean dueling(Entity mob, Entity opponent) {
        var duel = duels.get(mob.getUUID());
        return duel != null && opponent != null && duel.player().equals(opponent.getUUID());
    }

    // ---- 凿冰 ----

    /** 寒玉洞里响了一声。返回他眼下听见了几份；人不在、已经输过、已经起身的不计。 */
    public static int disturb(ServerLevel level, String site, ServerPlayer player) {
        return instance.heard(level, site, player);
    }

    private int heard(ServerLevel level, String site, ServerPlayer player) {
        if (winner(level, site).isPresent() || !(level.getEntity(identity(Kind.ICE_SITTER, site)) instanceof Mob mob)
                || !mob.isAlive() || HumanoidReactions.busy(mob) || rising.containsKey(mob.getUUID())) {
            return 0;
        }
        long now = level.getGameTime();
        var before = noises.getOrDefault(site, new Noise(0, now));
        long faded = (now - before.last()) / QUIET;
        int count = (int) Math.max(0, before.count() - faded) + 1;
        noises.put(site, new Noise(count, now));
        if (count == STIR) {
            StoryHandover.play(mob, STIRRED, player);
            narrate(player, "ice_sitter.stir");
        } else if (count >= WAKE) {
            noises.remove(site);
            // 坐姿先撤，起身那段同一刻盖上来，中间不露站姿。背着身坐的，站起来再转。
            StoryPoses.rise(mob, SITTING);
            StoryHandover.play(mob, WOKEN, player);
            say(mob, player, "ice_sitter.wake");
            long up = now + Math.max(1, MobClipIndex.ticks("gesture_" + WOKEN).orElse(0));
            rising.put(mob.getUUID(), new Rising(player.getUUID(), up, up + MobClipIndex.ticks(GUARD_UP).orElse(0)));
        }
        return count;
    }

    /** 起身做完，转过来抬手起架，再动手。途中挨了打的，人形反应已经让他还手，这里不再管。 */
    private void rise(ServerLevel level, Mob mob, Rising up) {
        long now = level.getGameTime();
        var player = level.getServer().getPlayerList().getPlayer(up.player());
        if (!mob.isAlive() || HumanoidReactions.busy(mob) || player == null || !player.isAlive()
                || player.level() != level) {
            rising.remove(mob.getUUID());
            MobAnimationServer.stop(mob, GUARD_UP);
            return;
        }
        if (now == up.guard()) {
            StoryHandover.cut(mob);
            RivalDuel.face(mob, player);
            MobAnimationServer.play(mob, GUARD_UP);
        }
        if (now >= up.fight()) {
            rising.remove(mob.getUUID());
            HumanoidReactions.provoke(mob, player);
            MobAnimationServer.stop(mob, DRAW_BARE);
            // 起架停在末帧、自己不会结束：收掉，露出底下的架势。
            MobAnimationServer.stop(mob, GUARD_UP);
        }
    }

    // ---- 单挑 ----

    void talk(ServerPlayer player, Mob chief) {
        if (!near(player, chief) || HumanoidReactions.busy(chief) || dueling(chief)) {
            return;
        }
        RivalDuel.face(chief, player);
        if (chief.level() instanceof ServerLevel level && winner(level, site(chief)).isPresent()) {
            say(chief, player, "fort_chief.beaten");
            return;
        }
        say(chief, player, "fort_chief.greet");
        String nonce = offers.put(player, chief.getStringUUID(), chief.getDisplayName(), chief.getUUID());
        player.sendSystemMessage(Component.empty()
                .append(StoryChat.button(TEXT + DUEL, Component.translatable(TEXT + "hint." + DUEL), ChatFormatting.AQUA,
                        new StoryChat.Selection(nonce, 0, 0)))
                .append("  ")
                .append(StoryChat.button(WuxiaRoad.PREFIX + "later", WuxiaRoad.text("hint.later"), ChatFormatting.GRAY,
                        new StoryChat.Selection(nonce, 0, StoryChat.LATER))));
    }

    private static boolean near(ServerPlayer player, Mob mob) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative() && player.level() == mob.level()
                && player.distanceToSqr(mob) <= REACH * REACH;
    }

    /** 他原来坐的那一格；老存档里放下的人等下次巡到才补上，没有为空。 */
    private static Optional<BlockPos> seat(Mob mob) {
        return seatTag(mob).map(tag -> BlockPos.of(Long.parseLong(tag[0])));
    }

    private static Optional<String[]> seatTag(Mob mob) {
        return mob.entityTags().stream().filter(tag -> tag.startsWith(SEAT)).findFirst()
                .map(tag -> tag.substring(SEAT.length()).split("/"));
    }

    /** 没分出胜负、自己走回来的练功人，照原来的朝向坐下接着练。 */
    private void returned(Mob mob) {
        if (is(mob, Kind.ICE_SITTER) && mob.level() instanceof ServerLevel level && winner(level, site(mob)).isEmpty()
                && seat(mob).filter(seat -> seat.closerToCenterThan(mob.position(), 1.5)).isPresent()) {
            face(mob, Float.parseFloat(seatTag(mob).orElseThrow()[1]));
            StoryPoses.ground(mob, SITTING);
        }
    }

    private static String site(Mob mob) {
        String prefix = TAG + ".site.";
        return mob.entityTags().stream().filter(tag -> tag.startsWith(prefix)).findFirst()
                .map(tag -> tag.substring(prefix.length())).orElse("");
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection click) {
        var round = offers.find(player, click).orElse(null);
        if (round == null) {
            return Optional.empty();
        }
        if (click.option() == StoryChat.LATER) {
            return Optional.of(StoryChat.accepted(player, click, WuxiaRoad.text("later"),
                    WuxiaRoad.text("reply.later")));
        }
        if (player.isCreative()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_creative"));
        }
        if (click.option() != 0 || !player.isAlive() || player.isSpectator()) {
            return Optional.of(StoryChat.unavailable());
        }
        // 没成的不用掉这一轮：太远、他正忙，过会儿还能点。
        if (!(player.level().getEntity(round.offer()) instanceof Mob chief) || !near(player, chief)) {
            return Optional.of(StoryChat.tooFar(round.name()));
        }
        if (winner(player.level(), site(chief)).isPresent()) {
            return Optional.of(StoryChat.changed());
        }
        if (!challenge(player, chief)) {
            return Optional.of(StoryChat.unavailable());
        }
        return Optional.of(StoryChat.accepted(player, click, Component.translatable(TEXT + DUEL),
                Component.translatable(TEXT + "fort_chief.agreed")));
    }

    /** 服务端复核后开打；测试也走这里。 */
    boolean challenge(ServerPlayer player, Mob chief) {
        if (!near(player, chief) || dueling(chief) || duels.values().stream().anyMatch(duel -> duel.player().equals(player.getUUID()))
                || HumanoidReactions.busy(chief) || winner(player.level(), site(chief)).isPresent()) {
            return false;
        }
        bodies.mend(chief, "meridian_story:fort_duel");
        duels.put(chief.getUUID(), new Duel(player.getUUID(), player.level().getGameTime() + ACCEPT));
        HumanoidVisitors.restrain(chief);
        chief.setPose(Pose.STANDING);
        RivalDuel.face(chief, player);
        StoryHandover.play(chief, "fort_chief_accept", player);
        say(chief, player, "fort_chief.begin");
        return true;
    }

    // ---- 打 ----

    private void hurt(LivingEntity target, Entity attacker) {
        if (target instanceof Mob mob && attacker instanceof ServerPlayer player
                && (is(mob, Kind.FORT_CHIEF) || is(mob, Kind.ICE_SITTER))) {
            struck.put(mob.getUUID(), player.getUUID());
            stung.put(mob.getUUID(), mob.level().getGameTime());
            if (is(mob, Kind.ICE_SITTER) && winner((ServerLevel) mob.level(), site(mob)).isEmpty()) {
                pressing.putIfAbsent(mob.getUUID(), new Duel(player.getUUID(), mob.level().getGameTime()));
            }
            // 他还在应战你就动了手：不等了。
            long now = mob.level().getGameTime();
            if (dueling(mob, player) && duels.get(mob.getUUID()).from() > now) {
                duels.put(mob.getUUID(), new Duel(player.getUUID(), now));
                StoryHandover.cut(mob);
            }
        }
    }

    /**
     * 刚挨了一下，紧跟着正面再来的一下他格开，随即还一手。绕到背后、隔远了射、他手臂还没缓过来，都格不了：
     * 站着抢攻占不到便宜，会走位的照样打得着。
     */
    private boolean parries(LivingEntity target, DamageSource source) {
        if (!(target instanceof Mob mob) || !(is(mob, Kind.FORT_CHIEF) || is(mob, Kind.ICE_SITTER))
                || !(source.getEntity() instanceof ServerPlayer player) || source.getDirectEntity() != player
                || !(mob.level() instanceof ServerLevel level) || winner(level, site(mob)).isPresent()
                || !(dueling(mob, player) || HumanoidReactions.busy(mob))) {
            return false;
        }
        long now = level.getGameTime();
        Long last = stung.get(mob.getUUID());
        var toward = player.position().subtract(mob.position());
        if (last == null || now - last > PRESSED || now < guardAt.getOrDefault(mob.getUUID(), now)
                || mob.getViewVector(1).dot(toward) <= 0) {
            return false;
        }
        stung.remove(mob.getUUID());
        guardAt.put(mob.getUUID(), now + HumanoidTempo.attackInterval(mob, ENGAGE));
        owe(mob);
        boolean armed = !mob.getMainHandItem().isEmpty();
        // 人人共用的格挡受击：持兵器的横兵器架，空手的抱架。
        MobAnimationServer.play(mob, (armed ? GuardStyle.WEAPON : GuardStyle.ARMS).clip(GuardMotion.HIT));
        level.playSound(null, mob.getX(), mob.getY(), mob.getZ(), armed ? SoundEvents.SHIELD_BLOCK.value()
                : SoundEvents.PLAYER_ATTACK_NODAMAGE, SoundSource.NEUTRAL, 0.8F, 1);
        return true;
    }

    /**
     * 人形反应隔几刻就替来客碰对手一下，轻得几乎不掉血，却占着对手的受击间隔，他们自己照兵器出的那一下总也落不下去。
     * 单挑时、练功的人还手时由 {@link #close} 一下一下出，公用的那一下不算；打在旁人身上的照算。
     */
    private boolean grazes(LivingEntity target, DamageSource source, float amount) {
        return amount <= GRAZE && source.is(DamageTypes.MOB_ATTACK) && source.getEntity() instanceof Mob mob
                && source.getDirectEntity() == mob && !landing
                && (dueling(mob, target) || presses(mob, target));
    }

    /** 练功的人正冲着这个人还手；打别人的不归这里管。 */
    private boolean presses(Mob mob, LivingEntity target) {
        var fight = pressing.get(mob.getUUID());
        return fight != null && fight.player().equals(target.getUUID());
    }

    private void owe(Mob mob) {
        long now = mob.level().getGameTime();
        closing.put(mob.getUUID(), now + CHASE);
        owed.putIfAbsent(mob.getUUID(), now);
    }

    private void paid(Mob mob) {
        closing.remove(mob.getUUID());
        owed.remove(mob.getUUID());
    }

    /** 逼上去还一下：够得着就出手，够不着接着追，追过了时候就算了。 */
    private void close(Mob mob, ServerPlayer player) {
        Long until = closing.get(mob.getUUID());
        if (until == null) {
            return;
        }
        if (mob.level().getGameTime() > until) {
            paid(mob);
            return;
        }
        if (!mob.isWithinMeleeAttackRange(player) || !mob.hasLineOfSight(player)) {
            HumanoidVisitors.engage(mob, player);
            stride(mob, player);
            return;
        }
        // 对手刚挨过一下，紧跟着的这一下几乎不算数：等这一息过去再落。
        if (player.invulnerableTime > STAGGER) {
            return;
        }
        // 正出着一式、又没人抢攻：让他把那一式出完，这一下留着，不算追过了时候。
        if (HumanoidRestrictions.locked(mob) || (casting(mob).isPresent() && !hurried(mob))) {
            closing.put(mob.getUUID(), mob.level().getGameTime() + CHASE);
            return;
        }
        // 被人贴身抢攻，或者那一式拖得太久：弃了起手，先还这一下。
        casting(mob).ifPresent(cast -> TechniqueFabric.service().interceptCast(mob.getUUID(), cast));
        mob.setNoAi(false /* noAi */);
        mob.setTarget(player);
        landing = true;
        try {
            strike(mob, player);
        } finally {
            landing = false;
        }
        mob.swing(InteractionHand.MAIN_HAND);
        paid(mob);
    }

    /**
     * 只差一两步就够得着时自己跨上去：人形大脑想撤的时候寻路会被它改走，光靠追永远差那么一点。快慢照他自己的腿脚；
     * 被制住、脚不沾地、正出着一式又没人抢攻时不跨。
     */
    private void stride(Mob mob, ServerPlayer player) {
        var toward = player.position().subtract(mob.position()).horizontal();
        if (toward.length() > STRIDE || Math.abs(player.getY() - mob.getY()) > 1 || !mob.onGround()
                || !mob.hasLineOfSight(player) || HumanoidRestrictions.locked(mob)
                || (casting(mob).isPresent() && !hurried(mob))) {
            return;
        }
        var pace = toward.normalize().scale(mob.getAttributeValue(Attributes.MOVEMENT_SPEED));
        mob.setDeltaMovement(pace.x, mob.getDeltaMovement().y, pace.z);
    }

    /**
     * 来客公用的那一下不论拿什么兵器都一样轻；他们照手里的兵器和自己的臂力打。人形大脑想撤的时候不让近身手落下去
     * （腿法缓不过来、两臂没了力气都会想撤），守着地方的人贴着身照样转过来还这一下。
     */
    private static void strike(Mob mob, ServerPlayer player) {
        var level = (ServerLevel) mob.level();
        if (HumanoidBrain.blocksMelee(mob)) {
            RivalDuel.face(mob, player);
            player.hurtServer(level, level.damageSources().mobAttack(mob),
                    (float) mob.getAttributeValue(Attributes.ATTACK_DAMAGE));
        } else {
            mob.doHurtTarget(level, player);
        }
    }

    /** 他这会儿不等那一式出完：刚挨了打或刚格过一下，或者这一下已经欠得太久。 */
    private boolean hurried(Mob mob) {
        long now = mob.level().getGameTime();
        Long last = stung.get(mob.getUUID());
        return last != null && now - last <= PRESSED || now < guardAt.getOrDefault(mob.getUUID(), now)
                || now - owed.getOrDefault(mob.getUUID(), now) >= PATIENCE;
    }

    /** 他正出着的那一式这一次的编号。 */
    private static Optional<String> casting(Mob mob) {
        return TechniqueFabric.service().observe(mob.getUUID()).map(seen -> TechniqueState.read(seen.body()))
                .filter(progress -> progress.hasActiveCast())
                .map(progress -> progress.getActiveCast().getRequest().getCastId());
    }

    private void calm(Mob mob) {
        paid(mob);
        stung.remove(mob.getUUID());
        guardAt.remove(mob.getUUID());
    }

    private void tick(MinecraftServer server) {
        for (var level : server.getAllLevels()) {
            for (var hit : new ArrayList<>(struck.entrySet())) {
                if (level.getEntity(hit.getKey()) instanceof Mob mob) {
                    struck.remove(hit.getKey());
                    var player = server.getPlayerList().getPlayer(hit.getValue());
                    if (player != null && mob.isAlive() && winner(level, site(mob)).isEmpty() && low(mob)) {
                        concede(level, mob, player);
                    }
                }
            }
            for (var up : List.copyOf(rising.entrySet())) {
                if (level.getEntity(up.getKey()) instanceof Mob mob) {
                    rise(level, mob, up.getValue());
                }
            }
            for (var duel : List.copyOf(duels.entrySet())) {
                if (level.getEntity(duel.getKey()) instanceof Mob chief) {
                    step(server, chief, duel.getValue());
                }
            }
            for (var fight : List.copyOf(pressing.entrySet())) {
                if (level.getEntity(fight.getKey()) instanceof Mob mob) {
                    press(server, mob, fight.getValue());
                }
            }
        }
        yielding.clear();
        spared.clear();
    }

    private boolean low(LivingEntity entity) {
        return spared.contains(entity.getUUID()) || entity.getHealth() <= entity.getMaxHealth() * YIELD;
    }

    /** 练功的人挨了打：人形反应替他认准了人，这里按手臂的快慢一下一下逼上去，不光等原版近战。 */
    private void press(MinecraftServer server, Mob mob, Duel fight) {
        var player = server.getPlayerList().getPlayer(fight.player());
        long fought = mob.level().getGameTime() - fight.from();
        boolean over = player == null || !player.isAlive() || player.level() != mob.level()
                || player.distanceTo(mob) > WALK_OFF || !mob.isAlive();
        if (!over && BoutEvasion.spoiled(mob, player, true /* inside */)) {
            standDown(mob);
            say(mob, player, "ice_sitter.evaded");
            seat(mob).ifPresent(seat -> HumanoidReactions.walkHome(mob, seat));
            return;
        }
        // 头一下打上来时反应还没立起来，隔一回再看他还打不打。
        if (over || (fought >= ENGAGE && !HumanoidReactions.busy(mob))) {
            pressing.remove(mob.getUUID());
            calm(mob);
            return;
        }
        if (fought >= ENGAGE && fought % HumanoidTempo.attackInterval(mob, ENGAGE) == 0) {
            owe(mob);
        }
        close(mob, player);
    }

    /** 不打了：账清掉，手收住。 */
    private void standDown(Mob mob) {
        duels.remove(mob.getUUID());
        pressing.remove(mob.getUUID());
        calm(mob);
        HumanoidReactions.forget(mob);
        HumanoidVisitors.restrain(mob);
        mob.setPose(Pose.STANDING);
    }

    private void step(MinecraftServer server, Mob chief, Duel duel) {
        var player = server.getPlayerList().getPlayer(duel.player());
        boolean gone = player == null || !player.isAlive() || player.level() != chief.level()
                || player.distanceTo(chief) > WALK_OFF;
        boolean evaded = !gone && chief.isAlive() && !low(player)
                && BoutEvasion.spoiled(chief, player, true /* inside */);
        if (gone || !chief.isAlive() || low(player) || evaded) {
            StoryHandover.cut(chief);
            standDown(chief);
            if (player != null && chief.isAlive()) {
                say(chief, player, gone ? "fort_chief.left" : evaded ? "fort_chief.evaded" : "fort_chief.won");
            }
            return;
        }
        long fought = chief.level().getGameTime() - duel.from();
        if (fought >= 0 && fought % HumanoidTempo.attackInterval(chief, ENGAGE) == 0) {
            owe(chief);
        }
        if (fought >= 0) {
            close(chief, player);
        }
    }

    /** 认输：先记账，收手站住；拿着流火的松手把刀留在地上，归赢他的人捡，自己换一把寻常钢刀。往后再打他只求饶、走开。 */
    private void concede(ServerLevel level, Mob mob, ServerPlayer player) {
        String site = site(mob);
        var beaten = Beaten.get(level.getServer());
        beaten.sites.put(site, player.getStringUUID());
        beaten.setDirty();
        duels.remove(mob.getUUID());
        pressing.remove(mob.getUUID());
        calm(mob);
        yielding.add(mob.getUUID());
        HumanoidDuties.standGround(mob, false /* enabled */);
        HumanoidReactions.forget(mob);
        HumanoidVisitors.restrain(mob);
        mob.setPose(Pose.STANDING);
        String key = is(mob, Kind.FORT_CHIEF) ? Kind.FORT_CHIEF.key : Kind.ICE_SITTER.key;
        say(mob, player, key + ".yield");
        if (is(mob, Kind.FORT_CHIEF)) {
            mob.removeTag(EMBER);
            surrender(level, mob, player);
        }
        StoryReactions.assign(mob, StoryReactions.KEEPER, TAG + "." + site, mob.blockPosition());
    }

    /** 跪下、松手、自己站起来。手里是流火的刀落在地上；寻常钢刀他自己捡回去。 */
    private static void surrender(ServerLevel level, Mob chief, ServerPlayer player) {
        var ember = StoryDivine.carried(StoryDivine.FLOWING_EMBER).getItem();
        var blade = chief.getMainHandItem().is(ember)
                ? StoryDivine.claim(player, StoryDivine.FLOWING_EMBER, Kind.FORT_CHIEF.key)
                : Optional.<ItemStack>empty();
        // 单挑里手断了，钢刀早已掉在别处：没有刀可搁。
        boolean disarmed = chief.getMainHandItem().isEmpty();
        var own = new ArrayList<ItemEntity>();
        StoryHandover.begin(chief, player, "fort_chief_yield", YIELD_RELEASE, taker ->
                blade.ifPresentOrElse(stack -> {
                    StoryHandover.lay(level, chief, stack, player.getUUID());
                    taker.ifPresent(winner -> narrate(winner, "fort_chief.given"));
                }, () -> {
                    if (!disarmed) {
                        own.add(StoryHandover.rest(level, chief, new ItemStack(TownSabers.STEEL_SABER)));
                    }
                }), () -> {
            own.forEach(Entity::discard);
            wield(chief, StoryDivine.spare(StoryDivine.FLOWING_EMBER));
        });
    }

    @Override
    public boolean protects(Hit hit) {
        // 玩家打他：没认输以前打不死。单挑里他打玩家：也不打死。
        var target = hit.target();
        if (target instanceof Mob mob && (is(mob, Kind.FORT_CHIEF) || is(mob, Kind.ICE_SITTER))) {
            return hit.attacker() instanceof ServerPlayer && mob.level() instanceof ServerLevel level
                    && winner(level, site(mob)).isEmpty();
        }
        return hit.attacker() != null && dueling(hit.attacker(), target);
    }

    @Override
    public void spared(Hit hit) {
        spared.add(hit.target().getUUID());
        hurt(hit.target(), hit.attacker());
    }

    private static void say(Mob mob, ServerPlayer player, String key) {
        HumanoidSpeech.SPOKE.invoker().spoke(mob, player, Component.translatable(TEXT + key));
    }

    private static void narrate(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.translatable(TEXT + key).withStyle(ChatFormatting.GRAY,
                ChatFormatting.ITALIC));
    }
}
