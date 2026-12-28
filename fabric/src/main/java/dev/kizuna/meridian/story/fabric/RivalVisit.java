package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.fabric.MeridianCommands;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.CrisisRules;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * 陈恪来冢前探墓：守墓人首次祭扫过、学会月弧轻撩和连珠两剑后，下一次回冢到场就见到他，不走冢边来客的抽签。
 * 约剑走原版聊天按钮；应约由服务端复核后交给比试，散场写冷却、破架写「已赢待传」。
 * 胜后他接着问学不学《寻隙剑谱》；改日、退出或有式境界不到时，往后回冢他再来接着教，不用再比。
 *
 * <p>首见（用户 12-04 勾定，走查 4G）：首次祭扫过、还没学会那两手的，同一趟回冢他先来露一面：向碑行礼，
 * 认出旧剑，问那两手，约好练成再来，然后走。约剑的条件不变。</p>
 */
final class RivalVisit {
    private static final String PREFIX = "story.meridian_story.rival.";
    private static final int ACCEPT = 0;
    private static final int DECLINE = 1;
    /** 约剑和口授的邀请各用一个修订号：胜后留在聊天栏里的约剑按钮按过期处理。 */
    private static final long DUEL = 1;
    private static final long LESSON = 2;
    /** 认招后停这么多刻再问学不学，头顶那句认招先让人看完。 */
    private static final int ASK_DELAY = 60;
    /**
     * 首见一幕的节拍（刻）：行礼、转身、认剑、问那两手、亮剑约定、告辞。手势期间 PA-Mobs 锁着朝向，前一段播完才能转身；
     * 剪辑长度依次是行礼 72、认剑 60、问 52、约定 58 刻，各留几刻起播和收尾。转身后隔 24 刻再做手势，让客户端的身子转到位。
     */
    static final int INTRO_TURN = 78;
    static final int INTRO_GREET = 102;
    static final int INTRO_ASK = 168;
    static final int INTRO_PROMISE = 226;
    static final int INTRO_LEAVE = 292;
    static final String TOMB_BOW = "chenke_tomb_bow";
    static final String PROMISE = "chenke_promise";
    /**
     * 陈恪自己的动作（12-04 动作表，剪辑由 opus-npc-acts 做；剪辑到之前不借现成的，没剪辑时他就站着）：
     * 抱剑等人的姿态，认出旧剑、问那两手、约剑、口授剑谱的手势。架子被拆时的笑骂在 {@link RivalDuel}。
     */
    static final String WAIT = "chenke_wait";
    /** 首见、口授时垂手站着（PA-Mobs 的平和待机）；等人时抱剑，比试时两样都收起。 */
    static final String HANDS_DOWN = MobIdlePoses.CALM_PREFIX + "hands_down";
    /** 已发过剑的陈恪带这个标签；带着的不再补剑。 */
    static final String ARMED = "meridian_story.rival_armed";
    static final String RECOGNIZE = "chenke_recognize";
    static final String ASK = "chenke_ask";
    static final String INVITE = "chenke_invite";
    static final String TEACH = "chenke_teach";
    /** 到场先认剑再约剑：PA-Mobs 按到达顺序排着播，同一刻到的按名字排（invite 会抢在 recognize 前），所以隔两刻再点。 */
    static final int INVITE_AFTER = 2;
    private final StoryStore store;
    private final Map<UUID, Arrival> arrivals = new HashMap<>();
    private final Map<UUID, Offer> offers = new HashMap<>();
    private final Set<UUID> summoned = new HashSet<>();
    private final Map<UUID, Long> recognized = new HashMap<>();
    /** 正在演首见一幕的：开场的那一刻（世界刻）和已经走到第几拍。 */
    private final Map<UUID, Intro> intros = new HashMap<>();
    /**
     * 这一趟已经开过场（首见或约剑的头一句）的人。按这一趟记，不看他的身子在不在：上一趟送走时他所在的区块没载入的话，
     * 身子会留到下次载入，「已在场」就会把开场跳过去，人杵在冢前占着空坪（12-05 整仓 za）。
     */
    private final Set<UUID> greeted = new HashSet<>();
    /** 刚口授过、等他把剑收回来再告辞的守墓人：当刻送走的话，那段动作来不及播。 */
    private final Set<UUID> parting = new HashSet<>();

    private static final class Intro {
        final long start;
        int beat;

        Intro(long start) {
            this.start = start;
        }
    }

    /** 本次回冢开头的判定：来没来、婉拒过没有。整个逗留期都按这一次算。 */
    /** intro：这次是为首见才来（不是约剑或接着教）；首见还没开演就不再该演时（例如旧识的签先挂上了），就不来了。 */
    private record Arrival(long enteredAt, boolean due, boolean intro) {
        Arrival(long enteredAt, boolean due) {
            this(enteredAt, due, false /* intro */);
        }
    }

    /** 发给本人的当前邀请：票据和它属于约剑还是口授。 */
    private record Offer(String nonce, long revision) { }

    RivalVisit(StoryStore store) {
        this.store = store;
        RivalDuel.ENDED.register(this::ended);
    }

    /** 调试入口 /meridian debug rival summon [玩家]：跳过来访条件，本人在冢前时请他到场，复核与比试照常。 */
    void registerCommand() {
        MeridianCommands.register(MeridianCommands.Branch.DEBUG, "rival", MeridianCommands.GAMEMASTER,
                (node, registry) -> {
                    var summon = Commands.literal("summon");
                    MeridianCommands.optionalPlayers(summon, (parent, targets) -> parent.executes(
                            command -> summon(command.getSource(), targets.resolve(command))));
                    node.then(summon);
                });
    }

    private int summon(CommandSourceStack source, Collection<ServerPlayer> players) {
        for (var player : players) {
            summoned.add(player.getUUID());
        }
        source.sendSuccess(() -> Component.literal("陈恪会在本人到冢前、空坪空着时到场：" + players.size() + " 人"),
                false /* broadcastToOps */);
        return players.size();
    }

    /** 冢边抽签之前调用：陈恪这次在场就返回真，空坪由他占用。 */
    boolean visit(ServerPlayer player, StoryStore.View view, GraveSite site, long enteredAt) {
        UUID owner = player.getUUID();
        if (!arrival(player, view, enteredAt).due()) {
            return false;
        }
        var level = (ServerLevel) player.level();
        UUID guest = guest(owner);
        // 上一趟告辞的他还在往外走：不半路叫回来，等他走没影了再说。
        if (level.getEntity(guest) instanceof Mob leaving && HumanoidVisitors.withdrawing(leaving)) {
            return true;
        }
        if (!site.receive(level, owner, guest)) {
            return false;
        }
        // 调试请来的那一次等到空坪空出来才算数。
        summoned.remove(owner);
        // 陈恪不寻路走不来：冢边此刻有人看得见就先占着空坪等，玩家转开视线他才在那儿（不当面冒出来，用户 12-15）；
        // 一直被盯着就一直不现身（orch 12-16 20:14）。
        if (level.getEntity(guest) == null && !HumanoidVisitors.clearToAppear(level, site.guest(), guest)) {
            return true;
        }
        var arrived = arrive(level, site.guest(), guest);
        if (arrived.isEmpty()) {
            return true;
        }
        var rival = arrived.orElseThrow();
        if (HumanoidReactions.profileOf(rival).isEmpty()) {
            // 比试以外挨打：就地还手（他本来打不死）。
            StoryReactions.assign(rival, StoryReactions.DUELIST, GraveVisits.LINE);
        }
        if (HumanoidReactions.busy(rival)) {
            return true;
        }
        if (parting.contains(owner)) {
            if (!StoryPoses.gesturing(rival)) {
                send(player);
            }
            return true;
        }
        boolean opening = greeted.add(owner);
        if (opening && introducing(view, player)) {
            begin(player, rival, site);
            return true;
        }
        if (intros.containsKey(owner)) {
            perform(player, rival, site, level.getGameTime());
            return true;
        }
        // 等着应约时抱剑等人；比试开场时收起（见 RivalDuel），散场后回来接着等。
        // 破架后那段笑骂先做完：这时摆上等人的姿态，挨打没过三秒会被当成还在打斗，手势就断了。
        if (!RivalDuel.engaged(guest) && (opening || !StoryPoses.gesturing(rival))) {
            rival.removeTag(HANDS_DOWN);
            StoryPoses.pose(rival, WAIT);
        }
        if (opening) {
            greet(player, rival, view);
        } else if (!RivalDuel.engaged(guest)) {
            RivalDuel.face(rival, player);
            // 同一次回冢里刚破了架：认招说完，他接着问学不学。
            if (RivalLessons.owed(view) && !asked(owner) && paused(owner, level.getGameTime())) {
                recognized.remove(owner);
                ask(player, rival, "teach_offer");
            }
        }
        return true;
    }

    private Arrival arrival(ServerPlayer player, StoryStore.View view, long enteredAt) {
        // 新的一次回冢：上次的邀请作废，来不来按这次开头算；调试请来的这次照来。
        UUID owner = player.getUUID();
        var arrival = arrivals.get(owner);
        if (arrival == null || arrival.enteredAt() != enteredAt) {
            offers.remove(owner);
            greeted.remove(owner);
            // 首见演到一半走出冢区的，这一幕就此作罢（见过已记下）。
            intros.remove(owner);
            parting.remove(owner);
            arrival = new Arrival(enteredAt, due(player, view));
        }
        if (summoned.contains(owner)) {
            arrival = new Arrival(enteredAt, true /* due */);
        } else if (!arrival.due() && !intros.containsKey(owner) && introducing(view, player)) {
            // 首见在同一趟回冢里刚祭扫完就来，不等下一趟。
            arrival = new Arrival(enteredAt, true /* due */, true /* intro */);
        } else if (arrival.intro() && !intros.containsKey(owner) && !introducing(view, player)) {
            // 为首见要来、空坪却被别的守墓人占着，等空出来时旧识的签已经挂上：首见让给旧识，
            // 这次按约剑的条件算。不然他到了场既不演首见，也约不了剑，就一直杵在冢前占着空坪（12-06 整仓 hf）。
            arrival = new Arrival(enteredAt, due(player, view));
        }
        arrivals.put(owner, arrival);
        return arrival;
    }

    private static boolean due(ServerPlayer player, StoryStore.View view) {
        // 旧识的见面挂着时让给旧识。赢过的人有式待传他就来接着教；
        // 没赢的首次祭扫过、已会月弧轻撩和连珠两剑才来约剑，散场当天不再来。
        GraveKeeper grave = view.progress().getGrave();
        var meeting = view.progress().getLinesMap().get(GraveVisits.LINE);
        boolean friendWaiting = grave.getLot().equals("friend") && meeting != null && meeting.getEnding().isEmpty();
        if (friendWaiting) {
            return false;
        }
        if (grave.getRivalWon()) {
            return RivalLessons.owed(view);
        }
        long now = view.facts().ticks();
        boolean resting = grave.hasRivalSetback() && now - grave.getRivalSetback() < CrisisRules.DAY_TICKS;
        return grave.getFirstSwept() && !resting && ready(player);
    }

    /** 该演首见：首次祭扫过、没见过、没比过，也还没学会那两手（学会了直接约剑）；旧识的见面挂着时让给旧识。 */
    static boolean introducing(StoryStore.View view, ServerPlayer player) {
        GraveKeeper grave = view.progress().getGrave();
        var meeting = view.progress().getLinesMap().get(GraveVisits.LINE);
        boolean friendWaiting = grave.getLot().equals("friend") && meeting != null && meeting.getEnding().isEmpty();
        return grave.getFirstSwept() && !grave.getRivalMet() && !grave.getRivalWon() && !grave.hasRivalSetback()
                && !friendWaiting && !ready(player);
    }

    private void begin(ServerPlayer player, Mob rival, GraveSite site) {
        // 先记下见过，一幕演到一半走开也不再重演；下次他就照约剑的条件来。
        if (!store.change(player, current -> met(current))) {
            send(player);
            return;
        }
        intros.put(player.getUUID(), new Intro(player.level().getGameTime()));
        site.anchor().ifPresent(stone -> StoryPoses.face(rival, Vec3.atBottomCenterOf(stone)));
        StoryChat.narrate(player, PREFIX + "first.scene");
        handsDown(rival);
        StoryPoses.gesture(rival, TOMB_BOW);
    }

    private static Progress met(StoryStore.View view) {
        var progress = view.progress();
        if (!GraveVisits.ORIGIN.equals(view.facts().origin()) || progress.getGrave().getRivalMet()) {
            return progress;
        }
        return progress.toBuilder().setGrave(progress.getGrave().toBuilder().setRivalMet(true /* rivalMet */)).build();
    }

    private void perform(ServerPlayer player, Mob rival, GraveSite site, long now) {
        var intro = intros.get(player.getUUID());
        long elapsed = now - intro.start;
        if (intro.beat == 0 && elapsed >= INTRO_TURN) {
            intro.beat = 1;
            RivalDuel.face(rival, player);
        } else if (intro.beat == 1 && elapsed >= INTRO_GREET) {
            intro.beat = 2;
            RivalDuel.face(rival, player);
            StoryPoses.gesture(rival, RECOGNIZE);
            speak(rival, player, "first.greeting");
        } else if (intro.beat == 2 && elapsed >= INTRO_ASK) {
            intro.beat = 3;
            RivalDuel.face(rival, player);
            StoryPoses.gesture(rival, ASK);
            speak(rival, player, "first.ask");
        } else if (intro.beat == 3 && elapsed >= INTRO_PROMISE) {
            intro.beat = 4;
            RivalDuel.face(rival, player);
            StoryPoses.gesture(rival, PROMISE);
            speak(rival, player, "first.promise");
        } else if (intro.beat == 4 && elapsed >= INTRO_LEAVE) {
            intros.remove(player.getUUID());
            StoryChat.narrate(player, PREFIX + "first.leave");
            send(player);
        }
    }

    /** 收起抱剑、垂手站着：他的手势首尾都在垂手站上，两段之间也不露拳架。 */
    private static void handsDown(Mob rival) {
        StoryPoses.drop(rival, WAIT);
        rival.addTag(HANDS_DOWN);
    }

    static boolean ready(ServerPlayer player) {
        var known = TechniqueFabric.service().known(player.getUUID()).stream()
                .map(entry -> entry.technique().getId())
                .toList();
        return known.contains(YunxiCombo.LIFT) && known.contains(YunxiCombo.TWIN);
    }

    /** 这么近（格）以内有玩家，陈恪告辞就得自己走远；和类人仓判「看得见」的范围一样。 */
    private static final double COMPANY = 48;

    /**
     * 送冢边的来客走。陈恪跟前有玩家时，不管这一刻有没有人看着他，都自己走开，走远、没人看见了才消失：
     * 玩家转个身再回头人就没了，也是凭空消失（用户 12-03，orch 12-27）。跟前没有玩家才当场清走。
     */
    static void dismiss(ServerLevel level, UUID visit) {
        if (!(level.getEntity(visit) instanceof RivalSwordsman rival) || !rival.isAlive()
                || !level.isPositionEntityTicking(rival.blockPosition())) {
            HumanoidVisitors.depart(level, visit);
            return;
        }
        if (HumanoidVisitors.withdrawing(rival)) {
            return;
        }
        var company = level.players().stream()
                .filter(player -> !player.isSpectator() && !player.hasDisconnected()
                        && player.distanceTo(rival) <= COMPANY)
                .min(Comparator.comparingDouble(player -> player.distanceToSqr(rival)));
        if (company.isEmpty()) {
            HumanoidVisitors.depart(level, visit);
            return;
        }
        // 抱剑等人的姿态收起再走。
        handsDown(rival);
        HumanoidReactions.forget(rival);
        HumanoidVisitors.withdraw(rival, company.get().getUUID());
    }

    /** 陈恪的身份按守墓人固定，重登后在场的同一人能重新绑定。 */
    static UUID guest(UUID owner) {
        String id = RivalSwordsman.ID + "/" + owner;
        return UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
    }

    /** 陈恪的已学式按档案四级起步；他口授的寻隙三式自己没学，只有守架。 */
    private static final int PRACTICE_LEVEL = 4;

    /**
     * 在落脚点请来陈恪（已在场则沿用），学会他的守架、按档案定等级并让他持剑。
     * 功法宿主还认不出他时为空，人留在原地，发起方下一刻再请就接着学（见 {@link #equip}）。
     */
    static Optional<RivalSwordsman> arrive(ServerLevel level, BlockPos feet, UUID visit) {
        // 刚传送到冢前时区块已载、实体分段还没接上：这时生成的人原版查不到，功法宿主也就认不出他（12-10 崩服）。
        if (!level.isPositionEntityTicking(feet)) {
            return Optional.empty();
        }
        var name = Component.translatable(PREFIX + "name");
        var rival = HumanoidVisitors.arrive(level, feet, visit, name, RivalSwordsman.type());
        return rival.filter(RivalVisit::equip);
    }

    /** 学式、定级、持剑；功法宿主还没接上他时什么也不做、返回假，等下一刻。 */
    private static boolean equip(Mob rival) {
        // 学式要读身体，第一次读会按物种出生身体；必须持兵器，徒手格挡几下就把前臂打废。
        if (!StoryScrolls.hosted(rival)) {
            return false;
        }
        try {
            learnGuard(rival);
        } catch (TechniqueService.NoHostException notYet) {
            // 宿主在这两步之间走掉（区块恰好卸下）：下一刻再来，不让异常冒到服务器 tick 外。
            return false;
        }
        // 剑只在头一回发：守墓人在冢前时每刻都会走到这里，之后被打掉、手断脱手都不再补，
        // 否则手断着每刻掉一把、下一刻再发一把，等于刷剑（12-14 用户实测）。旧档里已拿着剑的同样记下。
        if (rival.addTag(ARMED)) {
            if (rival.getMainHandItem().isEmpty()) {
                rival.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            }
        }
        // 打死不掉剑（掉落率 0）。手断了剑照样掉下来、玩家能缴他的械：治伤附属对兵器不看掉落率（用户 12-16 定「掉一次」）；
        // 掉了不补靠上面的发剑记号，记号跟着实体存档走，重进也不补。
        rival.setDropChance(EquipmentSlot.MAINHAND, 0);
        return true;
    }

    private static void learnGuard(Mob rival) {
        var service = TechniqueFabric.service();
        boolean known = service.known(rival.getUUID()).stream()
                .anyMatch(entry -> entry.technique().getId().equals(RivalDuel.GUARD));
        if (!known) {
            service.learn(rival.getUUID(), RivalDuel.GUARD);
        }
        // 已经练得更高的不降，重来时再补一遍也不改写。
        List<String> forms = service.known(rival.getUUID()).stream()
                .map(entry -> entry.technique().getId())
                .toList();
        service.raisePractice(rival.getUUID(), forms, PRACTICE_LEVEL);
        // 账本里他练得更高的、这些日子长的训练成长，接着落上去。
        StoryNotables.embody(rival, StoryNotables.CHEN_KE);
    }

    private void greet(ServerPlayer player, Mob rival, StoryStore.View view) {
        RivalDuel.face(rival, player);
        StoryNotables.greet(player, rival, StoryNotables.CHEN_KE);
        if (view.progress().getGrave().getRivalWon()) {
            // 赢过的人再回冢，他来接着教，不再比。
            StoryChat.narrate(player, PREFIX + "resume_scene");
            ask(player, rival, "resume");
            return;
        }
        StoryChat.narrate(player, PREFIX + "scene");
        StoryPoses.gesture(rival, RECOGNIZE);
        speak(rival, player, "greeting");
        StoryPoses.cue(rival, INVITE, INVITE_AFTER);
        invite(player, rival, "invite");
    }

    private void invite(ServerPlayer player, Mob rival, String line) {
        speak(rival, player, line);
        String nonce = offer(player.getUUID(), DUEL);
        player.sendSystemMessage(choices("accept", "decline", nonce, DUEL));
    }

    private void ask(ServerPlayer player, Mob rival, String line) {
        speak(rival, player, line);
        String nonce = offer(player.getUUID(), LESSON);
        player.sendSystemMessage(choices("teach_accept", "teach_defer", nonce, LESSON));
    }

    private boolean paused(UUID owner, long now) {
        Long at = recognized.get(owner);
        return at == null || now - at >= ASK_DELAY;
    }

    private boolean asked(UUID owner) {
        var offer = offers.get(owner);
        return offer != null && offer.revision() == LESSON;
    }

    private String offer(UUID owner, long revision) {
        // 同一张邀请重复点只重显；新的一次回冢、从约剑转到口授都换新的票据。
        var current = offers.get(owner);
        if (current == null || current.revision() != revision) {
            current = new Offer(UUID.randomUUID().toString(), revision);
            offers.put(owner, current);
        }
        return current.nonce();
    }

    private static Component choices(String accept, String decline, String nonce, long revision) {
        var yes = new StoryChat.Selection(nonce, revision, ACCEPT);
        var no = new StoryChat.Selection(nonce, revision, DECLINE);
        return Component.empty()
                .append(StoryChat.button(PREFIX + accept, Component.translatable(PREFIX + accept + "_hint"),
                        ChatFormatting.GOLD, yes))
                .append(" ")
                .append(StoryChat.button(PREFIX + decline, Component.translatable(PREFIX + decline + "_hint"),
                        ChatFormatting.GRAY, no));
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection selection) {
        // 票据只属于发出它的本人；陈恪不在场、修订号或选项不对都按过期处理。
        UUID owner = player.getUUID();
        var offer = offers.get(owner);
        if (offer == null || !offer.nonce().equals(selection.nonce())) {
            return Optional.empty();
        }
        Mob rival = null;
        if (player.level().getEntity(guest(owner)) instanceof Mob mob && mob.isAlive()) {
            rival = mob;
        }
        if (rival == null) {
            return Optional.of(StoryChat.gone(Component.translatable(PREFIX + "name")));
        }
        if (selection.revision() != offer.revision()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        if (selection.option() != ACCEPT && selection.option() != DECLINE) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        String labelKey;
        if (offer.revision() == LESSON) {
            labelKey = selection.option() == ACCEPT ? "teach_accept" : "teach_defer";
        } else if (selection.option() == ACCEPT) {
            labelKey = "accept";
        } else {
            labelKey = "decline";
        }
        Component label = Component.translatable(PREFIX + labelKey);
        if (offer.revision() == LESSON) {
            return lesson(player, rival, selection.option(), selection, label);
        }
        if (selection.option() == DECLINE) {
            return Optional.of(StoryChat.accepted(player, selection, label, decline(player)));
        }
        return accept(player, rival, selection, label);
    }

    private Optional<Component> accept(ServerPlayer player, Mob rival, StoryChat.Selection selection, Component label) {
        var arena = new RivalDuel.Arena(Level.OVERWORLD, rival.blockPosition());
        var refusal = RivalDuel.open(player, rival, arena);
        if (refusal.filter(RivalDuel.Refusal.BUSY::equals).isPresent()) {
            return Optional.of(Component.translatable(PREFIX + "busy"));
        }
        if (refusal.isPresent()) {
            // 不满足就由他开口点一句，邀请原样保留。
            invite(player, rival, refusal.orElseThrow().line);
            return Optional.of(Component.empty());
        }
        offers.remove(player.getUUID());
        return Optional.of(StoryChat.accepted(player, selection, label, Component.translatable(PREFIX + "stand")));
    }

    private Optional<Component> lesson(ServerPlayer player, Mob rival, int option, StoryChat.Selection selection,
                                       Component label) {
        // 只教本人记录里赢过的人；学成、留待传还是改日，这次回冢他都告辞。
        if (option == DECLINE) {
            speak(rival, player, "teach_deferred");
            send(player);
            return Optional.of(StoryChat.accepted(player, selection, label, Component.empty()));
        }
        var view = store.read(player).filter(current -> current.progress().getGrave().getRivalWon());
        if (view.isEmpty()) {
            offers.remove(player.getUUID());
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        var lesson = RivalLessons.teach(player, view.orElseThrow());
        store.change(player, current -> RivalLessons.record(current, lesson));
        // 先是跟着他走完一遍的旁白，再是他的告辞或交代。
        if (lesson.covered() != 0) {
            StoryChat.narrate(player, PREFIX + "taught");
            handsDown(rival);
            StoryPoses.gesture(rival, TEACH);
        }
        speak(rival, player, lesson.finished() ? "teach_done" : "teach_pending");
        if (lesson.covered() != 0) {
            // 邀请当刻作废，人等这段动作做完再走。
            offers.remove(player.getUUID());
            parting.add(player.getUUID());
        } else {
            send(player);
        }
        return Optional.of(StoryChat.accepted(player, selection, label, Component.empty()));
    }

    private Component decline(ServerPlayer player) {
        // 婉拒只管这一次回冢：他告辞，空坪让出来，下次回来再见。
        send(player);
        return Component.translatable(PREFIX + "declined");
    }

    private void send(ServerPlayer player) {
        // 这次回冢不再请他来：作废邀请，让出空坪，他随之离开。
        UUID owner = player.getUUID();
        offers.remove(owner);
        greeted.remove(owner);
        parting.remove(owner);
        var arrival = arrivals.get(owner);
        if (arrival != null) {
            arrivals.put(owner, new Arrival(arrival.enteredAt(), false /* due */));
        }
        var level = player.level().getServer().overworld();
        GraveSite.get(level).release(level, owner);
    }

    void leave(ServerPlayer player) {
        // 离线、死亡时先散场，场次结算要用到本人的剧情记录。
        RivalDuel.abort(player);
        offers.remove(player.getUUID());
        arrivals.remove(player.getUUID());
        summoned.remove(player.getUUID());
        recognized.remove(player.getUUID());
        intros.remove(player.getUUID());
        greeted.remove(player.getUUID());
        parting.remove(player.getUUID());
    }

    private void ended(RivalDuel.Ended ended) {
        // 破架落「已赢待传」并记下认招的那一刻；散场记下这一刻并送客，改天再约。
        ended.player().ifPresent(player -> store.change(player, view -> settle(view, ended.result())));
        // 破了他的架算他败；散场不算胜负。他还在场就把这一场练出来的经验读回账本。
        ended.guest().ifPresent(rival -> StoryNotables.settled(rival.level().getServer(), StoryNotables.CHEN_KE,
                ended.challenger(), outcome(ended.result()), ended.guest()));
        if (ended.result() == RivalDuel.Result.WON) {
            ended.player().ifPresent(player -> recognized.put(player.getUUID(), player.level().getGameTime()));
            return;
        }
        ended.guest().ifPresent(rival -> dismiss((ServerLevel) rival.level(), ended.rival()));
        ended.player().ifPresent(this::send);
    }

    private static Outcome outcome(RivalDuel.Result result) {
        // 约剑只有破架和散场两种收场，对到江湖人物的账上就是「应约人胜」和「不算」。
        if (result == RivalDuel.Result.WON) {
            return Outcome.WON;
        }
        return Outcome.LEFT;
    }

    private static Progress settle(StoryStore.View view, RivalDuel.Result result) {
        var progress = view.progress();
        if (!GraveVisits.ORIGIN.equals(view.facts().origin()) || !progress.hasGrave()) {
            return progress;
        }
        var grave = progress.getGrave();
        GraveKeeper next;
        if (result == RivalDuel.Result.WON) {
            next = grave.toBuilder().setRivalWon(true /* rivalWon */).build();
        } else {
            next = grave.toBuilder().setRivalSetback(view.facts().ticks()).build();
        }
        return progress.toBuilder().setGrave(next).build();
    }

    private static void speak(Mob rival, ServerPlayer player, String line) {
        HumanoidSpeech.SPOKE.invoker().spoke(rival, player, Component.translatable(PREFIX + line));
    }
}
