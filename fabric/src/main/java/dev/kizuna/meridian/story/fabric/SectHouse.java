package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.story.server.SectRules;
import dev.kizuna.meridian.story.server.SectRules.Refusal;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import dev.kizuna.meridian.technique.fabric.world.TechniqueStrikeScope;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastOutcome;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Hand;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.HandSide;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.server.TechniqueBinder;
import dev.kizuna.meridian.technique.server.TechniqueCastEndReason;
import dev.kizuna.meridian.technique.server.TechniqueCastEnded;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.meridian.technique.server.TechniqueState;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric.DamageEvent;
import dev.kizuna.playeranimation.server.ServerPlayerAnimations;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.EnumMap;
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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 白苇馆的师门：关泊声收人、逐式教《苇间剑谱》三卷、学完一卷给亲手抄的抄本，亲授的不许外传。
 * 收不收、教到哪、停不停课都由 {@link SectRules} 判，记在本人身体存档里；这里只管院子里发生的事。
 *
 * <p>上课：他把这一式比划一遍（只播动作，不出伤害），弟子当场学会，随后在院里练，完整使完一遍算一次；
 * 最后一遍要使到他身上，他接下来、不落伤害。守式反过来，他推一掌，架住算一次。
 * 课上的一段只在内存里，走开、下线、有人来约比试就散，练到哪儿留在存档里。他一次只教一个人。</p>
 */
final class SectHouse {
    static final String ASK = "sect_ask";
    static final String LEARN = "sect_learn";
    static final String OWN = "sect_own";
    static final String LEAVE = "sect_leave";
    static final String LEAVE_CONFIRM = "sect_leave_confirm";
    static final List<String> OPTIONS = List.of(ASK, LEARN, OWN, LEAVE, LEAVE_CONFIRM);
    static final List<String> VOLUMES = List.of("meridian_story:weijian_upper", "meridian_story:weijian_middle",
            "meridian_story:weijian_lower");
    /** 书里唯一的守式：他来推掌，弟子架住。 */
    static final String GUARD = "meridian_story:boat_guard";
    /** 打的是背后：最后一遍他背过身去等。 */
    private static final Set<String> BEHIND = Set.of("meridian_story:tail_cut", "meridian_story:turn_point");
    /** 看得见你使剑的距离。 */
    static final double NOTICE = 16;
    /** 慢掌：起手到掌收在腰侧、到推在身前、停住不动的末一刻，都照 guan_slow_palm 这段剪辑；横舟架浪架稳只撑六刻，要看准了起。 */
    static final int PALM_CHAMBER = 8;
    static final int PALM_REACH = 21;
    private static final int PALM_HELD = 24;
    /** 一掌过后隔这么久再推：横舟架浪收架以后要缓四秒。 */
    static final int PALM_REST = 100;
    /** 掌歇好了，弟子却站得够不着：等这么久叫他近些，之后每隔这么久再叫一回。 */
    private static final int PALM_CALL = 40;
    private static final int PALM_CALL_AGAIN = 300;
    /** 他推的这一掌只试架子，落在胸口；没架住就停在身前，不碰人。 */
    private static final double PALM_DOSE = 1;
    /** 横舟架浪护住身前左右各六十度。 */
    private static final double GUARD_FRONT = Math.cos(Math.toRadians(60));
    /** 比划完这一式就把剑收了，负手看弟子练。 */
    static final int SHOWN = 60;
    private static final String WATCH = "guan_watch";
    /** 侧着站的先转过身，过这么久再递帖：身子还在转就起手，会定在半路。 */
    private static final int TURN = 24;
    private static final double SIDEWAYS = 30;
    /** 递帖那一段（pupil_present_card 第 27 刻松手，guan_accept_card 第 12 刻进手、第 54 刻收进袖）：他几时伸手、接到、收好。 */
    private static final int CARD_REACHED = 15;
    static final int CARD_TAKEN = 27;
    private static final int CARD_SLEEVED = CARD_REACHED + 54;
    /** 他点过头，弟子行拜师礼；礼行完他才去忙别的。 */
    private static final int BOW = CARD_REACHED + 71;
    private static final int BOWED = BOW + 72;
    /** 站着不练这么久，这一课就散。 */
    static final int IDLE = 5 * 60 * 20;
    /** 递抄本那一段（guan_give_copy）里，书取到右手、换到左手、松手各在第几刻。 */
    static final int COPY_DRAWN = 16;
    static final int COPY_PASSED = 20;
    static final int COPY_GIVEN = 49;
    /** 出院子多远算走开：比比试的场地宽，练剑要腾挪。 */
    private static final double YARD = 16;
    /** 他已经领过练剑用的剑；被缴走的不再补，免得一把把刷。 */
    static final String ARMED = "meridian_story.sect_sword";

    /** 他看见你使他家的剑，说哪一种话。 */
    enum Remark { STRANGER, TAUGHT, EARLY }

    private static final class Lesson {
        private final UUID pupil;
        private final UUID master;
        private final String form;
        /** 这一课里正在使的那几次施放；met 是已经使到他身上、由他接下的。 */
        private final Set<String> casts = new HashSet<>();
        private final Set<String> met = new HashSet<>();
        private int idle;
        private int shown;
        /** 这一掌推到第几刻；负数是还要歇多久。 */
        private int palm = -PALM_REST;
        private boolean missed;
        /** 再过多久叫弟子站近些。 */
        private int call = PALM_CALL;

        private Lesson(UUID pupil, UUID master, String form) {
            this.pupil = pupil;
            this.master = master;
            this.form = form;
        }
    }

    /** 正把抄本递给弟子。松手那一刻才记「已给」，中途断了就还欠着，下回他说要学剑时先补上。 */
    private static final class Handing {
        private final UUID pupil;
        private final UUID master;
        private final String volume;
        private final ItemStack copy;
        private int age;

        private Handing(UUID pupil, UUID master, String volume, ItemStack copy) {
            this.pupil = pupil;
            this.master = master;
            this.volume = volume;
            this.copy = copy;
        }
    }

    /** 递帖到行完拜师礼这一段；已经入了门，中途断了只是礼没行完。 */
    private static final class Welcome {
        private final UUID pupil;
        private final UUID master;
        private int age;

        private Welcome(UUID pupil, UUID master, int age) {
            this.pupil = pupil;
            this.master = master;
            this.age = age;
        }
    }

    final SectRecords records;
    private final WuxiaSeat<?> seat;
    private final Map<UUID, Map<Remark, Long>> remarked = new HashMap<>();
    private Welcome welcome;
    private Lesson lesson;
    private Handing handing;
    final SectPlates plates = new SectPlates();

    SectHouse(SectRecords records, WuxiaSeat<?> seat) {
        this.records = records;
        this.seat = seat;
    }

    void register() {
        // 阶段监听只报守式这类持续施放，攻击式不报；每一次受理的回执两种都有。
        TechniqueFabric.CAST_OBSERVED.register(this::casting);
        TechniqueFabric.CAST_ENDED.register(this::ended);
        TechniqueScrollItem.READ.register((reader, copy) -> SectItems.pupil(copy)
                .filter(owner -> !owner.equals(reader.getUUID()))
                .ifPresent(owner -> records.copyLeaked(reader.level().getServer(), owner)));
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((target, source, amount) -> !caught(target, source));
        HumanoidReactions.STRUCK.register((mob, attacker, source) -> lesson != null
                && mob.getUUID().equals(lesson.master) && attacker != null
                && attacker.getUUID().equals(lesson.pupil) && lessonStrike(source).isPresent());
        VanillaDamageFabric.registerDamageObserver(this::observe);
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        // 存档之前先收回他手里的抄本、拜帖、名牌。
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            withdraw(server);
            dismissWelcome(server);
            plates.clear();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            lesson = null;
            handing = null;
            plates.clear();
            remarked.clear();
            welcome = null;
        });
    }

    // ---- 查询 ----

    /** 三卷里的式，照书里的顺序。 */
    static List<String> forms() {
        var registry = TechniqueFabric.service().registry();
        return VOLUMES.stream().flatMap(id -> registry.findVolume(id).stream())
                .flatMap(volume -> volume.getTechniquesList().stream()).map(TechniqueReference::getId).toList();
    }

    /** 正有人递帖、行拜师礼。 */
    boolean welcoming() {
        return welcome != null;
    }

    boolean teaching(UUID master) {
        return lesson != null && lesson.master.equals(master);
    }

    Optional<String> learning(UUID pupil) {
        return Optional.ofNullable(lesson).filter(open -> open.pupil.equals(pupil)).map(open -> open.form);
    }

    boolean member(ServerPlayer player) {
        return records.read(player).filter(now -> SectRules.member(now.record(), SectRules.BAIWEI)).isPresent();
    }

    private static boolean grudge(ServerPlayer player) {
        return Notables.relation(player.level().getServer(), StoryNotables.key(Master.GUAN_BOSHENG.key),
                player.getUUID()).filter(relation -> relation.getGrudge()).isPresent();
    }

    // ---- 交谈 ----

    /** 找他说话时师门这边能办的事：没拜师的可以请教，弟子可以学剑、回来说清、辞别。他在养伤时不收人也不上课。 */
    List<String> options(ServerPlayer player) {
        var now = records.read(player);
        if (now.isEmpty() || StoryNotables.laidUp(player, Master.GUAN_BOSHENG.key)) {
            return List.of();
        }
        var record = now.get().record();
        if (!SectRules.member(record, SectRules.BAIWEI)) {
            return record.getSect().isEmpty() ? List.of(ASK) : List.of();
        }
        return List.of(record.getMustAnswer() ? OWN : LEARN, LEAVE);
    }

    /** 点了师门这边的一项；所选已经回显过。 */
    void pick(ServerPlayer player, Mob master, String option) {
        switch (option) {
            case ASK -> ask(player, master);
            case LEARN -> learn(player, master);
            case OWN -> {
                if (records.change(player, (record, now) -> SectRules.own(record, now.day()))) {
                    speak(master, player, "sect.owned");
                }
            }
            case LEAVE -> {
                speak(master, player, "sect.leave.ask");
                seat.show(player, master, List.of(LEAVE_CONFIRM));
            }
            case LEAVE_CONFIRM -> {
                if (records.change(player, (record, now) -> SectRules.leave(record, SectRules.BAIWEI, now.day()))) {
                    if (learning(player.getUUID()).isPresent()) {
                        dismiss(player.level().getServer());
                    }
                    if (handing != null && handing.pupil.equals(player.getUUID())) {
                        withdraw(player.level().getServer());
                    }
                    SectQuarters.sync(player, false /* member */);
                    StoryPoses.gesture(master, "guan_farewell_pupil");
                    speak(master, player, "sect.left");
                }
            }
            default -> { }
        }
    }

    private Optional<Refusal> admission(ServerPlayer player) {
        return records.read(player).flatMap(now -> SectRules.admission(now.record(), now.morality(), grudge(player),
                now.day()));
    }

    private void ask(ServerPlayer player, Mob master) {
        var refusal = admission(player);
        speak(master, player, refusal.map(SectHouse::refused).orElse("sect.bring_card"));
        if (refusal.isEmpty()) {
            WuxiaSeat.narrate(player, "sect.bring_card.how");
        }
    }

    private static String refused(Refusal refusal) {
        return "sect.refuse." + refusal.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** 手持拜帖右键他：当面递帖。手里不是拜帖返回假，照常交谈。 */
    boolean present(ServerPlayer player, Mob master) {
        var held = player.getMainHandItem();
        if (!held.is(SectItems.CARD)) {
            return false;
        }
        var road = seat.records.read(player);
        if (!WuxiaSeat.near(player, master) || seat.engaged(master.getUUID()) || road.isEmpty()) {
            return true;
        }
        if (plates.away()) {
            speak(master, player, "hall.away");
            return true;
        }
        if (welcome != null) {
            // 正递着的那一帖还没收完，再点一下不算；别人来递的等一等。
            if (!welcome.pupil.equals(player.getUUID())) {
                speak(master, player, "sect.busy");
            }
            return true;
        }
        boolean aside = sideways(master, player);
        RivalDuel.face(master, player);
        if (!road.get().getIntroduced()) {
            speak(master, player, "hall.stranger");
            return true;
        }
        if (StoryNotables.laidUp(player, Master.GUAN_BOSHENG.key)) {
            speak(master, player, "sect.refuse.resting");
            return true;
        }
        var refusal = admission(player);
        if (refusal.isPresent()) {
            StoryPoses.gesture(master, "guan_decline_card");
            speak(master, player, refused(refusal.get()));
            return true;
        }
        if (!records.change(player, (record, now) -> SectRules.join(record, SectRules.BAIWEI, now.morality(),
                grudge(player), now.day()))) {
            return true;
        }
        SectQuarters.sync(player, true /* member */);
        welcome = new Welcome(player.getUUID(), master.getUUID(), aside ? -TURN : 0);
        return true;
    }

    private static boolean sideways(Mob master, ServerPlayer player) {
        double yaw = Math.toDegrees(Math.atan2(player.getZ() - master.getZ(), player.getX() - master.getX())) - 90;
        return Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw - master.yBodyRot)) > SIDEWAYS;
    }

    /** 弟子递帖，他接过来展开看、收进袖里，弟子再行礼；帖子在谁手里，看得见。 */
    private void welcome(MinecraftServer server) {
        var open = welcome;
        if (open == null) {
            return;
        }
        var player = server.getPlayerList().getPlayer(open.pupil);
        if (player == null || !player.isAlive() || player.isSpectator()
                || !(server.overworld().getEntity(open.master) instanceof Mob master) || !master.isAlive()
                || player.level() != master.level() || player.distanceTo(master) > NOTICE
                || seat.engaged(open.master) || HumanoidReactions.busy(master)
                || records.read(player).filter(now -> SectRules.member(now.record(), SectRules.BAIWEI)).isEmpty()) {
            dismissWelcome(server);
            return;
        }
        switch (open.age++) {
            case 0 -> ServerPlayerAnimations.play(player, "pupil_present_card");
            case CARD_REACHED -> StoryPoses.gesture(master, "guan_accept_card");
            case CARD_TAKEN -> {
                spend(player);
                SectProps.show(master, EquipmentSlot.MAINHAND, new ItemStack(SectItems.CARD));
                WuxiaSeat.narrate(player, "sect.joined");
                speak(master, player, "sect.joined.say");
            }
            case CARD_SLEEVED -> SectProps.clear(master);
            case BOW -> {
                ServerPlayerAnimations.play(player, "pupil_bow_master");
                // 行着礼，他安排住处。
                speak(master, player, "sect.room." + SectQuarters.get(server)
                        .lodging(server.overworld(), player.getUUID()).name().toLowerCase(java.util.Locale.ROOT));
            }
            case BOWED -> welcome = null;
            default -> { }
        }
    }

    /** 收走递出去的那一张；先收手里的，换了手就从身上找。 */
    private static void spend(ServerPlayer player) {
        if (player.getMainHandItem().is(SectItems.CARD)) {
            player.getMainHandItem().shrink(1);
        } else {
            net.minecraft.world.ContainerHelper.clearOrCountMatchingItems(player.getInventory(),
                    stack -> stack.is(SectItems.CARD), 1, false /* simulate */);
        }
    }

    private void dismissWelcome(MinecraftServer server) {
        if (welcome != null && server.overworld().getEntity(welcome.master) instanceof Mob master) {
            if (welcome.age <= CARD_TAKEN && server.getPlayerList().getPlayer(welcome.pupil) != null) {
                // 已经入了门，帖子没来得及递到也收走。
                spend(server.getPlayerList().getPlayer(welcome.pupil));
            }
            SectProps.clear(master);
        }
        welcome = null;
    }

    // ---- 上课 ----

    private void learn(ServerPlayer player, Mob master) {
        if (plates.away()) {
            speak(master, player, "hall.away");
            return;
        }
        if (seat.engaged(master.getUUID()) || handing != null || welcome != null
                || lesson != null && !lesson.pupil.equals(player.getUUID())) {
            speak(master, player, "sect.busy");
            return;
        }
        if (lesson == null && copies(player, master)) {
            return;
        }
        var found = records.read(player);
        if (found.isEmpty()) {
            return;
        }
        var now = found.get();
        var forms = forms();
        var refusal = SectRules.lesson(now.record(), SectRules.BAIWEI, forms, now.morality(), grudge(player),
                now.day());
        String form = now.record().getLesson();
        boolean resumed = refusal.equals(Optional.of(Refusal.UNFINISHED));
        if (!resumed) {
            var next = SectRules.next(now.record(), forms);
            boolean known = next.filter(id -> knows(player, id)).isPresent();
            if (refusal.isPresent() && !(known && refusal.get() == Refusal.TODAY)) {
                speak(master, player, refused(refusal.get()));
                return;
            }
            form = next.orElseThrow();
        }
        var lack = lacking(player, form);
        if (lack.isPresent()) {
            speak(master, player, "sect.not_ready");
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(lack.get())
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
            return;
        }
        // 先记下在学哪一式，再学会：中途断了，下回接着这一式时补学，不会当成他自己早就会的。
        if (!resumed) {
            boolean known = knows(player, form);
            if (!records.change(player, (record, at) -> SectRules.begin(record, SectRules.BAIWEI, forms,
                    at.morality(), grudge(player), known, at.day()))) {
                return;
            }
        }
        if (!knows(player, form)) {
            try {
                TechniqueFabric.service().learn(player.getUUID(), form);
            } catch (TechniqueService.LearningDeniedException denied) {
                speak(master, player, "sect.not_ready");
                return;
            }
        }
        lesson = new Lesson(player.getUUID(), master.getUUID(), form);
        StoryPoses.drop(master, WATCH);
        arm(master);
        RivalDuel.face(master, player);
        speak(master, player, "sect.form." + path(form));
        demonstrate(master, form);
        guide(player, master);
    }

    /** 告诉弟子这一遍该怎么使：照常练、使到他身上、绕到背后、等他推掌。 */
    private void guide(ServerPlayer player, Mob master) {
        records.read(player).filter(now -> !now.record().getLesson().isEmpty()).ifPresent(now -> {
            boolean last = SectRules.last(now.record(), now.aptitude());
            String key = lesson.form.equals(GUARD) ? "guard" : !last ? "practise"
                    : BEHIND.contains(lesson.form) ? "last_behind" : "last";
            WuxiaSeat.narrate(player, "sect.guide." + key,
                    net.minecraft.network.chat.Component.translatable("technique." + lesson.form.replace(':', '.')));
            if (!key.equals("last_behind")) {
                RivalDuel.face(master, player);
            } else {
                StoryPoses.face(master, master.position().scale(2).subtract(player.position()));
            }
        });
    }

    private static void demonstrate(Mob master, String form) {
        // 播这一式自己的剪辑，快慢照他此刻的身体；使不出来就只说不比划。
        StoryPractice.clip(master, form).ifPresent(clip ->
                MobAnimationServer.playFrom(master, clip.animation(), clip.startTick(), clip.rate()));
    }

    private static boolean knows(ServerPlayer player, String form) {
        return TechniqueFabric.service().known(player.getUUID()).stream()
                .anyMatch(entry -> entry.technique().getId().equals(form));
    }

    /** 这具身体眼下使不出这一式的缘由（差境界还是差经脉）；使得出为空。 */
    static Optional<String> lacking(ServerPlayer player, String form) {
        var service = TechniqueFabric.service();
        var observed = service.observe(player.getUUID());
        var definition = service.registry().findLatest(form);
        if (observed.isEmpty() || definition.isEmpty()) {
            return Optional.of("");
        }
        var side = player.getMainArm() == HumanoidArm.LEFT ? HandSide.LEFT : HandSide.RIGHT;
        var bound = TechniqueBinder.bind(observed.get().body(), definition.get(), Hand.MAIN_HAND, side);
        return bound.hasBinding() ? Optional.empty() : Optional.of(bound.getReason());
    }

    private static String path(String id) {
        return id.substring(id.indexOf(':') + 1);
    }

    private static void arm(Mob master) {
        if (master.getMainHandItem().isEmpty() && master.addTag(ARMED)) {
            master.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            master.setDropChance(EquipmentSlot.MAINHAND, 0);
        }
    }

    /** 散课：收回练剑用的剑。练到哪儿在存档里，下回接着来。 */
    void dismiss(MinecraftServer server) {
        if (lesson == null) {
            return;
        }
        var master = server.overworld().getEntity(lesson.master);
        lesson = null;
        if (master instanceof Mob mob) {
            StoryPoses.drop(mob, WATCH);
            disarm(mob);
        }
    }

    /** 剑还在他手里就收回，下回上课再拿；不在了（被缴走）就留着记号，不再补。 */
    static void disarm(Mob master) {
        if (master.entityTags().contains(ARMED) && master.getMainHandItem().is(Items.IRON_SWORD)) {
            master.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            master.removeTag(ARMED);
        }
    }

    void leave(ServerPlayer player) {
        remarked.remove(player.getUUID());
        if (handing != null && handing.pupil.equals(player.getUUID())) {
            withdraw(player.level().getServer());
        }
        if (learning(player.getUUID()).isPresent()) {
            dismiss(player.level().getServer());
        }
    }

    // ---- 练 ----

    private void casting(UUID caster, CastOutcome outcome) {
        if (!outcome.hasBinding() || outcome.getReplayed() || currentServer == null
                || currentServer.getPlayerList().getPlayer(caster) == null) {
            return;
        }
        // 回执里没有式名，从本人身体上正在使的那一次读。
        var request = TechniqueFabric.service().observe(caster)
                .map(seen -> TechniqueState.read(seen.body()).getActiveCast().getRequest())
                .filter(open -> open.getCastId().equals(outcome.getCastId()));
        if (request.isEmpty()) {
            return;
        }
        String form = request.get().getTechnique().getId();
        if (lesson == null || !caster.equals(lesson.pupil)) {
            notice(caster, form);
        } else if (form.equals(lesson.form)) {
            lesson.casts.add(outcome.getCastId());
            lesson.idle = 0;
        }
    }

    private void ended(TechniqueCastEnded event) {
        var open = lesson;
        if (open == null || !event.entityUuid().equals(open.pupil) || !open.casts.remove(event.castId())) {
            return;
        }
        boolean met = open.met.remove(event.castId());
        // 守式靠架住那一掌算，收架不算。
        if (!open.form.equals(GUARD) && (met || event.reason() == TechniqueCastEndReason.COMPLETED)) {
            count(met);
        }
    }

    /** 正在学的那一式这一下打在师父身上：是哪一次施放。 */
    private Optional<String> lessonStrike(DamageSource source) {
        return TechniqueStrikeScope.current(source).map(strike -> strike.effect())
                .filter(effect -> effect.getTechnique().getId().equals(lesson.form)).map(effect -> effect.getCastId());
    }

    /** 弟子使正在学的那一式打到他：他接下来，伤害不落。别的打法照常落。 */
    private boolean caught(LivingEntity target, DamageSource source) {
        if (lesson == null || !target.getUUID().equals(lesson.master) || source.getEntity() == null
                || !source.getEntity().getUUID().equals(lesson.pupil)) {
            return false;
        }
        var cast = lessonStrike(source);
        if (cast.isEmpty()) {
            return false;
        }
        if (lesson.met.add(cast.get())) {
            StoryPoses.gesture(target, "guan_receive_blade");
        }
        return true;
    }

    private void observe(DamageEvent event) {
        var open = lesson;
        if (open == null) {
            return;
        }
        UUID by = event.attacker() == null ? null : event.attacker().getUUID();
        if (event.target().getUUID().equals(open.master)) {
            // 课上挨了别的一下（弟子拿别的招打他，或旁人伤他）：这一课到此为止，挨打的反应照常走。
            dismiss(event.target().level().getServer());
            return;
        }
        if (open.form.equals(GUARD) && event.target().getUUID().equals(open.pupil) && open.master.equals(by)
                && event.input().guarded().isPresent()) {
            count(true /* met */);
        }
    }

    private void count(boolean met) {
        var open = lesson;
        var server = currentServer;
        var player = server == null ? null : server.getPlayerList().getPlayer(open.pupil);
        if (player == null || !(player.level().getEntity(open.master) instanceof Mob master)) {
            return;
        }
        var before = records.read(player);
        if (!records.change(player, (record, now) -> SectRules.practise(record, SectRules.BAIWEI, open.form,
                now.aptitude(), met, now.day()))) {
            // 最后一遍没使到他身上：再说一遍该怎么使。
            guide(player, master);
            return;
        }
        var after = records.read(player);
        if (after.isEmpty() || before.isEmpty() || !after.get().record().getLesson().isEmpty()) {
            boolean odd = after.map(now -> now.record().getInsight() / SectRules.INSIGHT_BASE % 2 == 1).orElse(false);
            StoryPoses.gesture(master, odd ? "guan_correct_wrist" : "guan_correct_stance");
            speak(master, player, odd ? "sect.correct.wrist" : "sect.correct.stance");
            guide(player, master);
            return;
        }
        dismiss(server);
        RivalDuel.face(master, player);
        StoryPoses.gesture(master, "guan_approve");
        speak(master, player, "sect.passed." + path(open.form));
        copies(player, master);
    }

    /** 学完了一卷、还没拿到抄本的，动手给他；没有欠着的返回 false。 */
    private boolean copies(ServerPlayer player, Mob master) {
        var record = records.read(player);
        if (record.isEmpty()) {
            return false;
        }
        for (String id : VOLUMES) {
            var forms = volumeForms(id);
            var stack = SectItems.copy(player, id);
            if (!forms.isEmpty() && stack.isPresent()
                    && SectRules.copy(record.get().record(), SectRules.BAIWEI, id, forms).isPresent()) {
                SectProps.clear(master);
                handing = new Handing(player.getUUID(), master.getUUID(), id, stack.get());
                return true;
            }
        }
        return false;
    }

    private static List<String> volumeForms(String id) {
        return TechniqueFabric.service().registry().findVolume(id).stream()
                .flatMap(volume -> volume.getTechniquesList().stream()).map(TechniqueReference::getId).toList();
    }

    /** 等他前一个手势做完，再取书、换手、递出去；书在他手里看得见，松手时到弟子手上。 */
    private void handOver(MinecraftServer server) {
        var open = handing;
        if (open == null) {
            return;
        }
        var player = server.getPlayerList().getPlayer(open.pupil);
        if (player == null || !player.isAlive() || player.isSpectator()
                || !(server.overworld().getEntity(open.master) instanceof Mob master) || !master.isAlive()
                || player.level() != master.level() || player.distanceTo(master) > NOTICE
                || seat.engaged(open.master) || HumanoidReactions.busy(master)) {
            withdraw(server);
            return;
        }
        if (open.age == 0) {
            if (StoryPoses.gesturing(master)) {
                return;
            }
            StoryPoses.face(master, player.position());
            StoryPoses.talk(master);
            StoryPoses.gesture(master, "guan_give_copy");
            speak(master, player, "sect.copy");
        }
        open.age++;
        if (open.age == COPY_DRAWN) {
            SectProps.show(master, EquipmentSlot.MAINHAND, open.copy);
        } else if (open.age == COPY_PASSED) {
            SectProps.clear(master);
            SectProps.show(master, EquipmentSlot.OFFHAND, open.copy);
        } else if (open.age >= COPY_GIVEN) {
            withdraw(server);
            var forms = volumeForms(open.volume);
            if (records.change(player, (record, now) -> SectRules.copy(record, SectRules.BAIWEI, open.volume, forms))) {
                StoryScrolls.give(player, open.copy);
                WuxiaSeat.narrate(player, "sect.copy.rule");
                copies(player, master);
            }
        }
    }

    private void withdraw(MinecraftServer server) {
        if (handing != null && server.overworld().getEntity(handing.master) instanceof Mob master) {
            SectProps.clear(master);
        }
        handing = null;
    }

    private MinecraftServer currentServer;

    private void tick(MinecraftServer server) {
        currentServer = server;
        welcome(server);
        if (server.getTickCount() % WuxiaSeat.SECOND == 0) {
            for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
                var leaks = SectLeaks.get(server);
                if (leaks.holds(player.getUUID()) && records.read(player).isPresent()) {
                    records.leaked(player);
                    leaks.clear(player.getUUID());
                }
                // 名册跟本人存档对齐；存档没读出来的先不动。
                records.read(player).ifPresent(now -> SectQuarters.sync(player,
                        SectRules.member(now.record(), SectRules.BAIWEI)));
            }
            SectQuarters.get(server).advance(server.overworld());
        }
        plates(server);
        handOver(server);
        var open = lesson;
        if (open == null) {
            return;
        }
        var player = server.getPlayerList().getPlayer(open.pupil);
        if (player == null || !player.isAlive() || player.isSpectator()
                || !(server.overworld().getEntity(open.master) instanceof Mob master) || !master.isAlive()
                || player.level() != master.level() || player.distanceTo(master) > YARD
                || seat.engaged(open.master) || HumanoidReactions.busy(master)) {
            dismiss(server);
            return;
        }
        if (++open.idle >= IDLE) {
            speak(master, player, "sect.idle");
            dismiss(server);
            return;
        }
        if (++open.shown == SHOWN) {
            disarm(master);
            StoryPoses.pose(master, WATCH);
        }
        if (open.form.equals(GUARD) && open.shown > SHOWN) {
            palm(open, player, master);
        }
    }

    /** 有弟子的名牌等着挂，他又闲着、有人在院里，就走进讲堂去挂。 */
    private void plates(MinecraftServer server) {
        var level = server.overworld();
        var master = seat.ground.actor(level);
        var post = seat.ground.post(level);
        if (master.isEmpty() || post.isEmpty() || seat.engaged(master.get().getUUID())) {
            plates.clear();
            return;
        }
        var quarters = SectQuarters.get(server);
        if (plates.away()) {
            plates.tick(master.get(), post.get(), quarters);
        } else if (lesson == null && handing == null && welcome == null && server.getTickCount() % WuxiaSeat.SECOND == 0
                && post.get().closerToCenterThan(master.get().position(), YARD)
                && level.players().stream().anyMatch(player -> !player.isSpectator()
                        && player.distanceTo(master.get()) <= NOTICE)) {
            plates.offer(master.get(), quarters);
        }
    }

    /**
     * 他隔一阵慢推一掌：先把掌收到腰侧，再推到弟子胸前停一停。掌到的时候弟子正面架着就算接住；
     * 没架住，掌停在身前不碰人，头一回说一句什么时候起架。
     */
    private void palm(Lesson open, ServerPlayer player, Mob master) {
        if (open.palm < 0) {
            open.palm++;
            return;
        }
        if (open.palm == 0) {
            if (StoryPoses.gesturing(master)) {
                return;
            }
            if (!master.isWithinMeleeAttackRange(player)) {
                if (--open.call == 0) {
                    open.call = PALM_CALL_AGAIN;
                    RivalDuel.face(master, player);
                    speak(master, player, "sect.palm.closer");
                }
                return;
            }
            open.call = PALM_CALL;
            RivalDuel.face(master, player);
            StoryPoses.gesture(master, "guan_slow_palm");
        }
        open.palm++;
        if (open.palm < PALM_REACH) {
            return;
        }
        if (guarded(open, player, master)) {
            open.palm = -PALM_REST;
            open.missed = false;
            // 接住以后由伤害观察记一遍（见 observe）；这一课可能就此学完。
            VanillaDamageFabric.damageDirect(new VanillaDamageFabric.DirectDamage(player,
                    player.damageSources().mobAttack(master), "chest", PALM_DOSE));
        } else if (open.palm >= PALM_HELD) {
            open.palm = -PALM_REST;
            if (!open.missed) {
                open.missed = true;
                WuxiaSeat.narrate(player, "sect.palm.missed", net.minecraft.network.chat.Component.translatable(
                        "technique." + GUARD.replace(':', '.')));
            }
        }
    }

    private static boolean guarded(Lesson open, ServerPlayer player, Mob master) {
        var toward = master.position().subtract(player.position()).multiply(1, 0, 1).normalize();
        return master.isWithinMeleeAttackRange(player)
                && player.getLookAngle().multiply(1, 0, 1).normalize().dot(toward) > GUARD_FRONT
                && TechniqueFabric.service().activeGuard(open.pupil)
                        .filter(state -> open.casts.contains(state.castId())).isPresent();
    }

    /** 这一掌推到第几刻，没在推是负数或零；测试照它起架。 */
    int palm() {
        return lesson == null ? 0 : lesson.palm;
    }

    /** 课上他推的那一掌点到为止，不会要命。 */
    boolean protects(LivingEntity target, net.minecraft.world.entity.Entity attacker) {
        return lesson != null && attacker != null && target.getUUID().equals(lesson.pupil)
                && attacker.getUUID().equals(lesson.master);
    }

    // ---- 看见他家的剑 ----

    private void notice(UUID caster, String form) {
        var player = currentServer == null ? null : currentServer.getPlayerList().getPlayer(caster);
        if (player == null || !origin(form).equals(Optional.of(SectRules.BAIWEI)) || !forms().contains(form)) {
            return;
        }
        var master = seat.ground.actor(currentServer.overworld()).filter(mob -> mob.level() == player.level()
                && mob.distanceTo(player) <= NOTICE && !seat.engaged(mob.getUUID()) && !teaching(mob.getUUID()) && !plates.away()
                && !HumanoidReactions.busy(mob) && mob.hasLineOfSight(player));
        var found = records.read(player);
        if (master.isEmpty() || found.isEmpty()) {
            return;
        }
        var record = found.get().record();
        var remark = !SectRules.member(record, SectRules.BAIWEI) ? Remark.STRANGER
                : SectRules.taught(record, form) || record.getPassedList().contains(form) ? Remark.TAUGHT
                : Remark.EARLY;
        long day = found.get().day();
        var said = remarked.computeIfAbsent(caster, id -> new EnumMap<>(Remark.class));
        if (Long.valueOf(day).equals(said.put(remark, day))) {
            return;
        }
        RivalDuel.face(master.get(), player);
        speak(master.get(), player, "sect.seen." + remark.name().toLowerCase(java.util.Locale.ROOT));
    }

    /** 这一式出自哪家；书上没写来路的为空。 */
    static Optional<String> origin(String form) {
        var registry = TechniqueFabric.service().registry();
        return registry.findLatest(form).flatMap(definition -> registry.originOf(
                TechniqueReference.newBuilder().setId(definition.getId()).setVersion(definition.getVersion()).build()));
    }

    private static void speak(Mob master, ServerPlayer player, String key) {
        WuxiaSeat.speak(master, player, key);
    }
}
