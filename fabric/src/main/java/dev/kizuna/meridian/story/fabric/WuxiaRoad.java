package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.fabric.MeridianCommands;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.origin.fabric.Origins;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * 村外一擂、一名证人：在村钟选取向与资质，钟边三位当事人按取向先后接待，贺灯草的擂约和渡口旧案的那笔证钱。
 * 渡口旧案往下查：向船娘问渡、由她引见贺灯草、同去清江渡认船钉、补认抄件，第五席可在清江渡石阶约她第四席。
 * 选项都走原版聊天；每个当事人给的各留一轮，服务端重核距离和本人进度后才入档。
 */
final class WuxiaRoad {
    static final Identifier ACTION = Identifier.parse("meridian_story:wuxia");
    static final String PREFIX = "story.meridian_story.wuxia.";
    static final String NODE = "jianghu";
    /** 抽签界面最多等去向这么久（刻）：只管那边何时弹出，去向的按钮过后照样能点。 */
    private static final int ASKING = 600;
    /** 「去向未定」连点时，隔这么久才重新列一遍。 */
    static final int ASK_AGAIN = 20;
    private static final String PATH_QUESTION = "path";
    private static final String CHALLENGE = "challenge";
    private static final String FERRY_CHALLENGE = "ferry_challenge";
    private static final String ASK = "ask_ferry";
    private static final String INTRODUCE = "introduce";
    private static final String NAILS = "nails";
    private static final String RECLAIM = "reclaim";
    /** 离开岗位这么远、又不在任何场次里，下次点钟时送回岗位：重启后丢了场次的人不会一直站在旧渡。 */
    private static final double STRAY = 8;
    private final PendingChoices<Offer> offers = new PendingChoices<>();
    // 选完出身卡、等身体和剧情进度读得到再问取向的人。
    /** 等着问取向的人和开场那一句旁白的键：选出身时是 ask.path.origin，守墓人首次祭扫后离冢时是 ask.path.grave。 */
    private final Map<UUID, String> pendingPath = new HashMap<>();
    /** 不在钟前那一问最近一次列出来的时刻。 */
    private final Map<UUID, Long> asked = new HashMap<>();
    /** 敲了钟、叫来的人还在路上的玩家 → 那口钟；人到齐了替他接着开场，他走开或下线就作罢。 */
    private final Map<UUID, BlockPos> calling = new HashMap<>();
    private static final int SECOND = 20;
    final WuxiaRecord records;
    final WuxiaBout bouts;
    final WuxiaFerryVisits visits;
    final WuxiaFerryBout ferryBouts;
    final WuxiaHall hall;
    /** 白苇馆的师门记录；指点后辈那一处教出去一式时问 {@link SectRecords#passedOn}。 */
    final SectRecords sect;
    final SectSteward steward;
    final WuxiaTerrace terrace;
    final WuxiaRiver river;

    private enum Page { PATH, APTITUDE, TALK }

    /**
     * 一张邀请：在哪口钟或对着谁、列了哪些选项；钟前的资质页还带着刚选的取向。
     * 选完出身卡后给的那一张不在钟前，village 为空，只核本人进度。
     */
    private record Offer(Page page, WuxiaVillage village, Contact contact, Path path, List<String> options) {
        /** 同一件事只留一轮：当事人各算各的，取向和资质不管在哪问都是同一问。 */
        String speaker() {
            return page == Page.TALK ? village.identity(contact).toString() : PATH_QUESTION;
        }

        Component name() {
            return Component.translatable(PREFIX + "name." + (page == Page.TALK ? contact.key : "bell"));
        }
    }

    WuxiaRoad(StoryStore store) {
        records = new WuxiaRecord(store);
        bouts = new WuxiaBout(records);
        visits = new WuxiaFerryVisits(records);
        ferryBouts = new WuxiaFerryBout(records, visits);
        sect = new SectRecords(store);
        hall = new WuxiaHall(records, sect);
        steward = new SectSteward(sect);
        terrace = new WuxiaTerrace(records);
        river = new WuxiaRiver(records);
    }

    void register() {
        WuxiaVillage.register();
        bouts.register();
        visits.register(ferryBouts);
        ferryBouts.register();
        hall.register();
        steward.register();
        terrace.register();
        river.register();
        QingjiangFerry.registerCommand();
        JianghuLayout.register();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            // 清江渡的位置由江湖布局定下以后逐块铺；有人在线时才推进，放完以后每刻只是一次判断。
            if (!server.getPlayerList().getPlayers().isEmpty()) {
                QingjiangFerry.get(server.overworld()).advance(server.overworld());
            }
        });
        UseItemCallback.EVENT.register((user, level, hand) -> {
            // 翻读抄件照常打开书页；服务端顺带核一下这份抄件能不能和已确认的案情对上。
            if (user instanceof ServerPlayer player) {
                read(player, player.getItemInHand(hand));
            }
            return InteractionResult.PASS;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % SECOND != 0) {
                return;
            }
            for (var call : List.copyOf(calling.entrySet())) {
                var player = server.getPlayerList().getPlayer(call.getKey());
                if (player == null || !near(player, call.getValue())) {
                    calling.remove(call.getKey());
                } else {
                    bell(player, call.getValue());
                }
            }
            for (UUID id : List.copyOf(pendingPath.keySet())) {
                var player = server.getPlayerList().getPlayer(id);
                if (player == null) {
                    pendingPath.remove(id);
                } else {
                    offerPath(player);
                }
            }
        });
        MeridianCommands.register(MeridianCommands.Branch.PROGRESSION, NODE, MeridianCommands.PLAYER,
                (node, context) -> MeridianCommands.optionalPlayers(node, (parent, targets) ->
                        parent.executes(command -> status(command.getSource(), targets.resolve(command)))));
        UseBlockCallback.EVENT.register((user, level, hand, hit) -> {
            if (user instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()
                    && level.getBlockState(hit.getBlockPos()).is(Blocks.BELL) && bell(player, hit.getBlockPos())) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
        UseEntityCallback.EVENT.register((user, level, hand, entity, hit) -> {
            // 钟边三人一律不开交易；潜行右键才是交谈。
            if (!(entity instanceof Mob actor) || WuxiaVillage.seat(actor).isEmpty()) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player && hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown()) {
                talk(player, actor);
            }
            return InteractionResult.SUCCESS;
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            offers.clear();
            calling.clear();
        });
    }

    void leave(ServerPlayer player) {
        pendingPath.remove(player.getUUID());
        calling.remove(player.getUUID());
        offers.leave(player);
        asked.remove(player.getUUID());
        bouts.leave(player);
        ferryBouts.leave(player);
        visits.leave(player);
        hall.leave(player);
        steward.leave(player);
        terrace.leave(player);
        river.leave(player);
    }

    /** 倒下了：正办着的、正打着的都作罢；列过的选项留着，人没下线就还能点。 */
    void fell(ServerPlayer player) {
        pendingPath.remove(player.getUUID());
        calling.remove(player.getUUID());
        bouts.leave(player);
        ferryBouts.leave(player);
        visits.leave(player);
        hall.fell(player);
        terrace.fell(player);
        river.fell(player);
    }

    private static boolean available(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative();
    }

    private static boolean near(ServerPlayer player, BlockPos pos) {
        return available(player) && pos.closerToCenterThan(player.position(), VillageEncounters.REACH);
    }

    /** 潜行右键村钟：没选过取向就列三种取向，选过的人看人物数值和下一步该找谁。 */
    boolean bell(ServerPlayer player, BlockPos pos) {
        var village = new WuxiaVillage(pos);
        var level = player.level();
        if (!near(player, pos) || !village.present(level)) {
            return false;
        }
        var snapshot = records.snapshot(player);
        if (snapshot.isEmpty()) {
            narrate(player, "not_ready");
            return true;
        }
        switch (village.gather(player, visits::away)) {
            case NO_ROOM -> {
                calling.remove(player.getUUID());
                narrate(player, "no_room");
                return true;
            }
            case COMING -> {
                // 钟声过后有人应声从远处走来：走到钟边才开场，这一刻不出字；每秒再看一次（见 register）。
                calling.put(player.getUUID(), village.bell());
                return true;
            }
            case READY -> calling.remove(player.getUUID());
        }
        regroup(village, level);
        // 白苇馆的院子、山洞外的石坪、河湾练武场：有江湖布局取布局里的那一处，老世界退到这口钟边（西、东南、西南）；
        // 一经定下不再变。
        WuxiaHall.settle(level, Optional.of(village));
        WuxiaTerrace.GROUND.settle(level, Optional.of(village.bell()));
        WuxiaRiver.GROUND.settle(level, Optional.of(village.bell()));
        var journey = snapshot.get().journey();
        if (journey.getPath().isEmpty()) {
            narrate(player, "ask.path");
            show(player, new Offer(Page.PATH, village, null, null, pathKeys()));
            return true;
        }
        report(player, player, journey);
        ahead(player, journey);
        // 钟边听来的：账本里近来出的事，至多两条；没有事就不加。
        StoryNotables.rumors(level.getServer()).forEach(rumor ->
                player.sendSystemMessage(rumor.copy().withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC)));
        return true;
    }

    /** 钟边的人离岗太远又不在任何场次里，送回岗位。 */
    private void regroup(WuxiaVillage village, net.minecraft.server.level.ServerLevel level) {
        // 只在两头都没人看见时挪：当着人瞬移就是用户点名的毛病；看得见的由挨打反应的回岗自己走回去。
        for (Contact contact : Contact.values()) {
            village.actor(level, contact).filter(actor -> !busy(actor)
                            && !HumanoidVisitors.seen(level, actor.blockPosition())).ifPresent(actor ->
                    village.post(level, contact).filter(feet -> !feet.closerToCenterThan(actor.position(), STRAY)
                                    && !HumanoidVisitors.seen(level, feet))
                            .ifPresent(feet -> WuxiaBout.place(actor, feet)));
        }
    }

    private boolean busy(Mob actor) {
        UUID id = actor.getUUID();
        return bouts.engaged(id) || ferryBouts.engaged(id) || visits.away(id);
    }

    private static String next(WuxiaJourney journey) {
        var path = WuxiaRules.path(journey).orElseThrow();
        if (!journey.getIntroduced()) {
            return "seek." + path.key;
        }
        if (!WuxiaRules.decided(journey, WuxiaRules.FERRY_FARE)) {
            return "next.fare";
        }
        if (journey.getSeat() == 0) {
            return "next.ring";
        }
        if (journey.getSeat() == WuxiaRules.FIFTH_SEAT) {
            return "next.ferry";
        }
        if (journey.getSeat() == WuxiaRules.FOURTH_SEAT) {
            return "next.hall";
        }
        if (journey.getSeat() == WuxiaRules.THIRD_SEAT) {
            return "next.terrace";
        }
        if (journey.getSeat() == WuxiaRules.SECOND_SEAT) {
            return "next.river";
        }
        // 已在榜首；鸣汀会眼下还开不了。
        return "next.top";
    }

    /**
     * 下一步该找谁。第四席指去白苇馆、第三席指去石坪、第二席指去河湾练武场（方向步数照江湖布局路标的写法，从本人脚下算）；
     * 坐上榜首是榜上的尽头，鸣汀会眼下还开不了。
     * 渡口旧案没对齐时另指回抄件；榜和旧案都走到尽头时，另起一行（未完待续）。
     */
    static void ahead(ServerPlayer player, WuxiaJourney journey) {
        String key = next(journey);
        boolean rested = WuxiaRules.caseRested(journey);
        switch (key) {
            case "next.hall", "next.terrace", "next.river" -> {
                var ground = switch (key) {
                    case "next.hall" -> WuxiaHall.GROUND;
                    case "next.terrace" -> WuxiaTerrace.GROUND;
                    default -> WuxiaRiver.GROUND;
                };
                narrate(player, key, ground.direction(player.level(), player.blockPosition()));
                if (!rested) {
                    narrate(player, "next.case");
                }
            }
            case "next.top" -> {
                narrate(player, key);
                narrate(player, rested ? "to_be_continued" : "next.case");
            }
            default -> narrate(player, key);
        }
    }

    static boolean rested(WuxiaRecord records, ServerPlayer player) {
        return records.read(player).map(WuxiaRules::caseRested).orElse(true);
    }

    /** 记下一件案情以后：三件事头一回都对上，旁白说一句此事尚未了结，再起一行（未完待续）。 */
    static void rest(WuxiaRecord records, ServerPlayer player, boolean before) {
        if (!before && rested(records, player)) {
            narrate(player, "case.rest");
            narrate(player, "to_be_continued");
        }
    }

    /** 潜行右键钟边的当事人：没见首站时指路，见过以后各说各知道的事，再给能办的选项。 */
    void talk(ServerPlayer player, Mob actor) {
        var seat = WuxiaVillage.seat(actor);
        if (seat.isEmpty() || !near(player, actor.blockPosition()) || actor.level() != player.level()) {
            return;
        }
        var contact = seat.get().contact();
        if (contact == Contact.FIGHTER && bouts.active(player.getUUID())
                || contact == Contact.WITNESS && ferryBouts.active(player.getUUID())) {
            return;
        }
        var errand = visits.errand(player.getUUID()).filter(ignored -> contact == Contact.WITNESS);
        if (errand.isPresent()) {
            // 约下她的人在清江渡找她说话：只提醒该去哪儿。
            speak(actor, player, Component.translatable(PREFIX + (errand.get() == WuxiaFerryVisits.Errand.NAILS
                    ? "nails.point" : "ferry.point")));
            return;
        }
        var snapshot = records.snapshot(player);
        if (snapshot.isEmpty()) {
            return;
        }
        var path = WuxiaRules.path(snapshot.get().journey());
        if (path.isEmpty()) {
            narrate(player, "at_bell");
            return;
        }
        if (!snapshot.get().journey().getIntroduced()) {
            if (contact != path.get().first) {
                speak(actor, player, Component.translatable(PREFIX + "redirect." + path.get().key));
                return;
            }
            if (!records.change(player, (journey, day) -> WuxiaRules.introduce(journey))) {
                return;
            }
            speak(actor, player, Component.translatable(PREFIX + "meet." + path.get().key));
        }
        records.snapshot(player).ifPresent(now -> converse(player, actor, seat.get(), now));
    }

    private void converse(ServerPlayer player, Mob actor, WuxiaVillage.Seat seat, WuxiaRecord.Snapshot now) {
        // 处置过证钱以后，三人都会叫出你的名字、说出你的品德，再补一句假押的线索；贺灯草另记着上一场擂。
        var journey = now.journey();
        var contact = seat.contact();
        StoryNotables.greet(player, actor, contact.key);
        boolean decided = WuxiaRules.decided(journey, WuxiaRules.FERRY_FARE);
        boolean spoke = false;
        if (decided) {
            // 他们说的是听来的你：没传开的坏事不在里头。
            int morality = records.known(player).orElse(journey).getMorality();
            var band = Component.translatable(PREFIX + "band." + Band.of(morality).key);
            speak(actor, player, Component.translatable(PREFIX + "clue." + contact.key,
                    StoryFabric.nicknames.styled(player),
                    signed(morality), band));
            spoke = true;
        }
        var options = new ArrayList<String>();
        if (contact == Contact.FIGHTER) {
            spoke |= recall(player, actor, journey);
            if (WuxiaRules.challengeable(journey, contact, now.day())) {
                if (StoryNotables.laidUp(player, contact.key)) {
                    spoke |= decline(player, actor, contact, StoryNotables.RESTING);
                } else {
                    options.add(CHALLENGE);
                    narrate(player, "terms.duel");
                }
            }
        }
        if (contact == Contact.WITNESS && WuxiaRules.challengeable(journey, contact, now.day())) {
            if (StoryNotables.laidUp(player, contact.key)) {
                spoke |= decline(player, actor, contact, "ferry." + StoryNotables.RESTING);
            } else {
                options.add(FERRY_CHALLENGE);
                narrate(player, "terms.ferry");
            }
        }
        if (!decided) {
            options.add(Fare.REFUND.act);
            options.add(Fare.KEEP.act);
            narrate(player, "fare." + contact.key);
        }
        if (contact == Contact.WITNESS) {
            options.addAll(ferryOptions(player, journey));
            if (WuxiaGifts.owed(player, journey, WuxiaRules.Master.YE_TINGJIANG)) {
                options.add(WuxiaGifts.ASK);
            }
        }
        if (!options.isEmpty()) {
            show(player, new Offer(Page.TALK, seat.village(), contact, null, options));
        } else if (!spoke) {
            speak(actor, player, Component.translatable(PREFIX + "idle." + contact.key));
        }
    }

    private static boolean decline(ServerPlayer player, Mob actor, Contact contact, String refusal) {
        // 本来约得了、只因他在养伤：不给约战的选项，他自己回绝一句，旁白再交代大概还要等多久。
        speak(actor, player, Component.translatable(PREFIX + "refuse." + refusal));
        StoryNotables.waitOut(player, actor, contact.key, refusal);
        return true;
    }

    /** 船娘那边能办的渡口旧案：问渡、引见贺灯草、同去认船钉、补认抄件。 */
    private static List<String> ferryOptions(ServerPlayer player, WuxiaJourney journey) {
        var options = new ArrayList<String>();
        var ferry = journey.getFerry();
        if (!ferry.getAsked()) {
            options.add(ASK);
        }
        if (WuxiaRules.introductionsLeft(journey) > 0) {
            options.add(INTRODUCE);
        }
        if (ferry.getAsked() && !WuxiaRules.knows(journey, Fact.LEAK)) {
            options.add(NAILS);
        }
        if (ferry.getAsked() && WuxiaCopy.carried(player, ferry.getCopySerial()) == 0) {
            options.add(RECLAIM);
        }
        return options;
    }

    private static boolean recall(ServerPlayer player, Mob actor, WuxiaJourney journey) {
        // 打过一场再来，他先说上回是怎么分的胜负；占了席就说往上还有谁。
        if (journey.getSeat() == WuxiaRules.FIFTH_SEAT) {
            speak(actor, player, Component.translatable(PREFIX + "seated"));
            return true;
        }
        if (journey.getSeat() == WuxiaRules.FOURTH_SEAT) {
            speak(actor, player, Component.translatable(PREFIX + "seated.above"));
            return true;
        }
        if (journey.getSeat() == WuxiaRules.THIRD_SEAT) {
            speak(actor, player, Component.translatable(PREFIX + "seated.above.third"));
            return true;
        }
        if (journey.getSeat() == WuxiaRules.SECOND_SEAT) {
            speak(actor, player, Component.translatable(PREFIX + "seated.above.second"));
            return true;
        }
        if (journey.getSeat() != 0) {
            speak(actor, player, Component.translatable(PREFIX + "seated.above.first"));
            return true;
        }
        var last = WuxiaRules.lastMatch(journey, Contact.FIGHTER);
        if (last.isEmpty()) {
            return false;
        }
        speak(actor, player, Component.translatable(PREFIX + "recall." + last.get().getOutcome()));
        return true;
    }

    /** 选完出身卡后给一次取向入口：不用到村钟，选定后照首站指路；已选过取向的不再问，旧角色仍在村钟补选。 */
    void chosen(ServerPlayer player) {
        ask(player, "ask.path.origin");
    }

    /**
     * 守墓人不在选出身时问取向（用户 12-04 勾定，走查 4G）：首次祭扫过、那一趟离冢时问一次，开场旁白换成冢前离开的口吻。
     * 「以后再说」和别的出身一样，往后到村钟补选。
     */
    void afterVigil(ServerPlayer player) {
        ask(player, "ask.path.grave");
    }

    private void ask(ServerPlayer player, String prompt) {
        pendingPath.put(player.getUUID(), prompt);
        offerPath(player);
    }

    /**
     * 眼下能不能在「江湖」窗里点开补选：出身已选、取向还没定。守墓人要等首次祭扫过（那之前不问，用户 12-04 勾定）。
     */
    boolean askable(ServerPlayer player) {
        if (!available(player)) {
            return false;
        }
        var origin = Origins.chosen(player);
        if (origin.isEmpty()) {
            return false;
        }
        return records.unsettled(player, origin.get().id().toString().equals(GraveVisits.ORIGIN));
    }

    /** 在「江湖」窗里点了「去向未定」：重新列一遍三种取向，先前没点的那一排照样能点。连点时一秒只列一遍，免得刷满聊天栏。 */
    void askAgain(ServerPlayer player) {
        boolean justListed = offers.current(player, PATH_QUESTION)
                .filter(offer -> offer.page() == Page.PATH && offer.village() == null).isPresent()
                && sinceAsked(player) < ASK_AGAIN;
        if (justListed) {
            openChoices(player);
        } else if (askable(player)) {
            ask(player, "ask.path.again");
        }
    }

    /**
     * 刚选完出身的那一问还没了结：等着问、列着没点，或选了取向正挑资质。选定、改日再谈、下线，或列出来满三十秒，都算了结；
     * 三十秒只管别的界面还等不等，按钮过后照样能点。
     * 别的整屏界面（抽签）等它了结再弹。
     */
    boolean asking(ServerPlayer player) {
        if (pendingPath.containsKey(player.getUUID())) {
            return true;
        }
        return offers.current(player, PATH_QUESTION).filter(offer -> offer.village() == null).isPresent()
                && sinceAsked(player) < ASKING;
    }

    private long sinceAsked(ServerPlayer player) {
        return player.level().getGameTime() - asked.getOrDefault(player.getUUID(), Long.MIN_VALUE / 2);
    }

    private void offerPath(ServerPlayer player) {
        // 选卡那一刻身体和剧情进度可能还读不到，读到以前每秒再试一次。
        var snapshot = records.snapshot(player);
        if (snapshot.isEmpty()) {
            return;
        }
        String prompt = pendingPath.remove(player.getUUID());
        if (prompt == null || !snapshot.get().journey().getPath().isEmpty()) {
            return;
        }
        narrate(player, prompt);
        show(player, new Offer(Page.PATH, null, null, null, pathKeys()));
        asked.put(player.getUUID(), player.level().getGameTime());
        // 选项在聊天里，要打开聊天框才点得着：替他打开。
        openChoices(player);
    }

    private static void openChoices(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, JianghuBearings.OPEN_CHOICES)) {
            ServerPlayNetworking.send(player, new JianghuBearings.OpenChoices());
        }
    }

    /** 不在钟前那一问答完了：替他打开的聊天框让客户端合上。 */
    private static void closeChoices(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, JianghuBearings.CLOSE_CHOICES)) {
            ServerPlayNetworking.send(player, new JianghuBearings.CloseChoices());
        }
    }

    private static List<String> pathKeys() {
        var keys = new ArrayList<String>();
        for (Path path : Path.values()) {
            keys.add(path.key);
        }
        return keys;
    }

    private void show(ServerPlayer player, Offer offer) {
        String nonce = offers.put(player, offer.speaker(), offer.name(), offer);
        var row = Component.empty();
        var options = offer.options();
        for (int index = 0; index < options.size(); index++) {
            var selection = new StoryChat.Selection(nonce, 0, index);
            String option = options.get(index);
            row.append(StoryChat.button(label(offer, option), hint(offer, option), color(offer, option), selection,
                    ACTION)).append("  ");
        }
        var later = new StoryChat.Selection(nonce, 0, StoryChat.LATER);
        var deferred = Component.translatable(PREFIX + "hint.later");
        player.sendSystemMessage(row.append(StoryChat.button(PREFIX + "later", deferred, ChatFormatting.GRAY, later,
                ACTION)));
    }

    private static String label(Offer offer, String option) {
        return switch (offer.page()) {
            case PATH -> PREFIX + "path." + option;
            case APTITUDE -> PREFIX + "aptitude." + option;
            case TALK -> PREFIX + option;
        };
    }

    private static Component hint(Offer offer, String option) {
        return switch (offer.page()) {
            case PATH -> Component.translatable(PREFIX + "preview." + option);
            case APTITUDE -> {
                MutableComponent text = Component.translatable(PREFIX + "hint.aptitude." + option);
                if (Integer.parseInt(option) == offer.path().aptitude) {
                    text.append("\n").append(Component.translatable(PREFIX + "hint.aptitude.default"));
                }
                yield text;
            }
            case TALK -> Component.translatable(PREFIX + "hint." + option);
        };
    }

    private static ChatFormatting color(Offer offer, String option) {
        if (offer.page() == Page.APTITUDE && Integer.parseInt(option) == offer.path().aptitude) {
            return ChatFormatting.GREEN;
        }
        if (offer.page() == Page.TALK && !option.equals(CHALLENGE) && !option.equals(FERRY_CHALLENGE)) {
            return ChatFormatting.GOLD;
        }
        return ChatFormatting.AQUA;
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection click) {
        // 每个当事人只认最近的一轮；走远、一时做不了的不用掉这一轮，进度已变的说清楚。
        var round = offers.find(player, click).orElse(null);
        if (round == null) {
            // 白苇馆关泊声、石坪姜照砚给的邀请各有一张。
            return hall.choose(player, click).or(() -> terrace.choose(player, click))
                    .or(() -> river.choose(player, click)).or(() -> steward.choose(player, click));
        }
        var offer = round.offer();
        var level = player.level();
        boolean atBell = offer.village() != null;
        int option = click.option();
        if (option != StoryChat.LATER && (option < 0 || option >= offer.options().size())) {
            return Optional.of(StoryChat.unavailable());
        }
        if (atBell && player.isCreative()) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_creative"));
        }
        if (atBell && !available(player)) {
            return Optional.of(StoryChat.unavailable());
        }
        if (offer.page() == Page.TALK) {
            var actor = offer.village().actor(level, offer.contact());
            if (actor.isEmpty()) {
                // 走到钟边还不见人，才说他不在；下回敲钟把他叫来，这一轮照样能点。
                boolean here = level.dimension() == Level.OVERWORLD && near(player, offer.village().bell());
                return Optional.of(here ? StoryChat.gone(round.name()) : StoryChat.tooFar(round.name()));
            }
            if (!near(player, actor.get().blockPosition())) {
                return Optional.of(StoryChat.tooFar(round.name()));
            }
            if (!offer.village().present(level)) {
                return Optional.of(StoryChat.unavailable());
            }
            return answer(player, actor.get(), offer, option, click);
        }
        if (records.read(player).filter(journey -> !journey.getPath().isEmpty()).isPresent()) {
            return Optional.of(StoryChat.changed());
        }
        if (atBell && (level.dimension() != Level.OVERWORLD || !near(player, offer.village().bell()))) {
            return Optional.of(StoryChat.tooFar(round.name()));
        }
        if (atBell && !offer.village().present(level)) {
            return Optional.of(StoryChat.unavailable());
        }
        if (option == StoryChat.LATER) {
            if (!atBell) {
                closeChoices(player);
            }
            return Optional.of(StoryChat.accepted(player, click, text("later"), text("reply.later")));
        }
        String picked = offer.options().get(option);
        Component label = Component.translatable(label(offer, picked));
        if (offer.page() == Page.PATH) {
            var path = Path.of(picked).orElseThrow();
            narrate(player, "ask.aptitude", text("path." + path.key));
            var aptitudes = WuxiaRules.APTITUDES.stream().map(String::valueOf).toList();
            show(player, new Offer(Page.APTITUDE, offer.village(), null, path, aptitudes));
            asked.put(player.getUUID(), player.level().getGameTime());
            return Optional.of(StoryChat.accepted(player, click, label, Component.empty()));
        }
        int aptitude = Integer.parseInt(picked);
        var path = offer.path();
        if (!records.change(player, (journey, day) -> start(player, journey, path, aptitude))) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        if (atBell) {
            offer.village().actor(level, path.first).ifPresent(actor ->
                    speak(actor, player, Component.translatable(PREFIX + "invite." + path.key)));
        } else {
            closeChoices(player);
        }
        narrate(player, "seek." + path.key);
        return Optional.of(StoryChat.accepted(player, click, label,
                text("started", text("path." + path.key), aptitude)));
    }

    private Optional<Component> answer(ServerPlayer player, Mob actor, Offer offer, int option,
                                       StoryChat.Selection selection) {
        if (option == StoryChat.LATER) {
            return Optional.of(StoryChat.accepted(player, selection, text("later"), text("reply.later")));
        }
        String picked = offer.options().get(option);
        Component label = Component.translatable(label(offer, picked));
        var village = offer.village();
        switch (picked) {
            case CHALLENGE -> {
                var refusal = bouts.open(player, actor, village);
                if (refusal.isPresent()) {
                    StoryNotables.waitOut(player, actor, Contact.FIGHTER.key, refusal.get());
                    return Optional.of(text("refuse." + refusal.get()));
                }
                speak(actor, player, Component.translatable(PREFIX + "bout.begin"));
                return Optional.of(StoryChat.accepted(player, selection, label, text("begin")));
            }
            case FERRY_CHALLENGE -> {
                var refusal = ferryBouts.open(player, actor, village);
                if (refusal.isPresent()) {
                    StoryNotables.waitOut(player, actor, Contact.WITNESS.key, refusal.get());
                    return Optional.of(text("refuse." + refusal.get()));
                }
                return Optional.of(StoryChat.accepted(player, selection, label,
                        text("ferry.booked", whereFerry(player, village))));
            }
            case ASK -> {
                return ask(player, actor, village, selection, label);
            }
            case INTRODUCE -> {
                return introduce(player, actor, village, selection, label);
            }
            case NAILS -> {
                if (ferryBouts.engaged(actor.getUUID())) {
                    return Optional.of(text("refuse.nails.busy"));
                }
                var refusal = visits.open(player, actor, village, WuxiaFerryVisits.Errand.NAILS);
                if (refusal.isPresent()) {
                    return Optional.of(text("refuse." + refusal.get()));
                }
                return Optional.of(StoryChat.accepted(player, selection, label,
                        text("nails.go", whereFerry(player, village))));
            }
            case RECLAIM -> {
                return reclaim(player, actor, selection, label);
            }
            case WuxiaGifts.ASK -> {
                // 老档补给：早已坐上第四席、她那一卷还没拿过。先回显所选，再由她给卷。
                var journey = records.read(player);
                if (journey.isEmpty()) {
                    return Optional.of(StoryChat.unavailable());
                }
                if (!WuxiaGifts.owed(player, journey.get(), WuxiaRules.Master.YE_TINGJIANG)) {
                    return Optional.of(StoryChat.changed());
                }
                var echoed = StoryChat.accepted(player, selection, label, Component.empty());
                WuxiaGifts.bestow(records, player, actor, WuxiaRules.Master.YE_TINGJIANG);
                return Optional.of(echoed);
            }
            default -> {
                return settleFare(player, offer.contact(), picked, selection, label);
            }
        }
    }

    /** 没记成的缘由：这件事已经办过了，还是一时办不了。 */
    private Component refused(ServerPlayer player, Predicate<WuxiaJourney> done) {
        return records.read(player).filter(done).isPresent() ? StoryChat.changed() : StoryChat.unavailable();
    }

    /** 问渡：只问一次；她讲清江渡和那条沉船，交出当年摊赔时发给船户的口供抄件，并说清江渡在哪。 */
    private Optional<Component> ask(ServerPlayer player, Mob actor, WuxiaVillage village,
                                    StoryChat.Selection selection, Component label) {
        if (!records.change(player, (journey, day) -> WuxiaRules.askFerry(journey).flatMap(WuxiaRules::issueCopy))) {
            return Optional.of(refused(player, journey -> journey.getFerry().getAsked()));
        }
        speak(actor, player, Component.translatable(PREFIX + "ferry.asked"));
        handCopy(player);
        if (QingjiangFerry.get(player.level()).site().isPresent()) {
            narrate(player, "ferry.where", whereFerry(player, village));
        } else {
            narrate(player, "ferry.unbuilt");
        }
        return Optional.of(StoryChat.accepted(player, selection, label, text("reply.asked")));
    }

    /** 清江渡在这口钟的哪个方向、多远；还没修好时说一声。 */
    private static Component whereFerry(ServerPlayer player, WuxiaVillage village) {
        return QingjiangFerry.get(player.level()).site()
                .map(site -> where(village.bell(), site.at(QingjiangFerry.TOP)))
                .orElseGet(() -> text("side.unknown"));
    }

    /** 由船娘引见贺灯草：他当面指给你看那只伤手；擂上已经听过就只说一句，事件 8 的那一回他再提那少年的父亲。 */
    private Optional<Component> introduce(ServerPlayer player, Mob actor, WuxiaVillage village,
                                          StoryChat.Selection selection, Component label) {
        var level = player.level();
        var fighter = village.actor(level, Contact.FIGHTER).filter(mob -> !busy(mob));
        if (fighter.isEmpty()) {
            return Optional.of(text("refuse.intro_busy"));
        }
        var before = records.read(player);
        if (before.isEmpty() || !records.change(player, (journey, day) -> WuxiaRules.introduceFighter(journey))) {
            return Optional.of(refused(player, journey -> WuxiaRules.introductionsLeft(journey) == 0));
        }
        var after = records.read(player).orElseThrow();
        boolean fresh = !WuxiaRules.knows(before.get(), Fact.SIGNER_HAND);
        boolean wasRested = WuxiaRules.caseRested(before.get());
        speak(actor, player, Component.translatable(PREFIX + "intro.lead"));
        speak(fighter.get(), player, Component.translatable(PREFIX + (fresh ? "intro.hand" : "intro.again")));
        if (!before.get().getFerry().getFatherHeard() && after.getFerry().getFatherHeard()) {
            speak(fighter.get(), player, Component.translatable(PREFIX + "intro.father"));
        }
        rest(records, player, wasRested);
        return Optional.of(StoryChat.accepted(player, selection, label, text("reply.introduced")));
    }

    /** 抄件丢了凭原案补认：她照当年那份再抄一份，旧的那份作废。身上还带着有效的那份就不补。 */
    private Optional<Component> reclaim(ServerPlayer player, Mob actor, StoryChat.Selection selection,
                                        Component label) {
        var journey = records.read(player);
        if (journey.isEmpty() || WuxiaCopy.carried(player, journey.get().getFerry().getCopySerial()) > 0) {
            return Optional.of(text("reply.has_copy"));
        }
        if (!records.change(player, (current, day) -> WuxiaRules.issueCopy(current))) {
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        handCopy(player);
        speak(actor, player, Component.translatable(PREFIX + "copy.reissued"));
        return Optional.of(StoryChat.accepted(player, selection, label, text("reply.reissued")));
    }

    private void handCopy(ServerPlayer player) {
        records.read(player).ifPresent(journey -> {
            var copy = WuxiaCopy.create(player, journey.getFerry().getCopySerial());
            if (!player.getInventory().add(copy)) {
                player.drop(copy, false /* throwRandomly */);
            }
        });
    }

    /** 翻读抄件：作废的旧抄件说一声；有效的那份在确认过船何时漏以后，看得出哪一行被调换过。 */
    void read(ServerPlayer player, ItemStack stack) {
        int serial = WuxiaCopy.serial(stack, player.getUUID());
        if (serial == 0) {
            return;
        }
        var journey = records.read(player);
        if (journey.isEmpty()) {
            return;
        }
        if (!WuxiaRules.validCopy(journey.get(), serial)) {
            narrate(player, "copy.void");
            return;
        }
        boolean wasRested = WuxiaRules.caseRested(journey.get());
        if (records.change(player, (current, day) -> WuxiaRules.readCopy(current, serial))) {
            narrate(player, "copy.altered");
            rest(records, player, wasRested);
        }
    }

    /** 事件 8 的少年谈完父亲，提一句父亲曾向船娘问案：船娘多引见一回贺灯草。只记一次，记下了返回真。 */
    boolean referDebt(ServerPlayer player) {
        return records.change(player, (journey, day) -> WuxiaRules.referDebt(journey));
    }

    /** target 在村钟的哪个方向、多远。 */
    private static Component where(BlockPos bell, BlockPos target) {
        int dx = target.getX() - bell.getX();
        int dz = target.getZ() - bell.getZ();
        String side;
        if (Math.abs(dx) >= Math.abs(dz)) {
            side = dx >= 0 ? "east" : "west";
        } else {
            side = dz >= 0 ? "south" : "north";
        }
        int distance = (int) Math.round(Math.sqrt((double) dx * dx + (double) dz * dz));
        return text("side." + side, distance);
    }

    private Optional<Component> settleFare(ServerPlayer player, Contact contact, String picked,
                                            StoryChat.Selection selection, Component label) {
        var fare = Fare.REFUND;
        if (picked.equals(Fare.KEEP.act)) {
            fare = Fare.KEEP;
        }
        var chosen = fare;
        if (!records.change(player, (journey, day) -> WuxiaRules.settle(journey, chosen))) {
            return Optional.of(refused(player, journey -> WuxiaRules.decided(journey, WuxiaRules.FERRY_FARE)));
        }
        // 这一笔只入一次账（上面的 change 把关）。当着贺灯草或叶停桨的面退的，那一位记这名玩家一分好；
        // 当着账房的面收下的，账房当这名玩家是拿了银子的人，也记一分。
        if (chosen == Fare.REFUND && contact != Contact.CLERK) {
            StoryNotables.befriended(player, contact.key, StoryNotables.REFUND_FAVOR);
        } else if (chosen == Fare.KEEP && contact == Contact.CLERK) {
            StoryNotables.befriended(player, contact.key, StoryNotables.KEEP_FAVOR);
        }
        return Optional.of(StoryChat.accepted(player, selection, label, text("paid." + chosen.act)));
    }

    /** /meridian progression jianghu [玩家]：品德与段名、资质、江湖榜席次和最近三笔缘由。 */
    private int status(CommandSourceStack source, Collection<ServerPlayer> players) {
        int shown = 0;
        for (ServerPlayer player : players) {
            var journey = records.read(player);
            if (journey.isEmpty()) {
                source.sendFailure(text("status.unready", player.getName()));
            } else if (journey.get().getPath().isEmpty()) {
                source.sendSuccess(() -> text("status.unset", player.getName()), false /* broadcast */);
                shown++;
            } else {
                report(source, player, journey.get());
                shown++;
            }
        }
        return shown;
    }

    private static void report(CommandSourceStack source, ServerPlayer player, WuxiaJourney journey) {
        for (var line : lines(player, journey)) {
            source.sendSuccess(() -> line, false /* broadcast */);
        }
    }

    private static void report(ServerPlayer reader, ServerPlayer player, WuxiaJourney journey) {
        lines(player, journey).forEach(reader::sendSystemMessage);
    }

    private static List<Component> lines(ServerPlayer player, WuxiaJourney journey) {
        int morality = journey.getMorality();
        var lines = new ArrayList<Component>();
        lines.add(text("status.head", player.getName(), text("path." + journey.getPath())));
        lines.add(text("status.values", signed(morality), text("band." + Band.of(morality).key),
                journey.getAptitude(), text("seat." + journey.getSeat())));
        lines.add(ladder(journey));
        lines.add(upward(player, journey));
        var news = StoryNotables.news(player.level().getServer());
        if (!news.isEmpty()) {
            var line = text("status.news");
            for (int i = 0; i < news.size(); i++) {
                if (i > 0) {
                    line.append(text("status.news.separator"));
                }
                line.append(news.get(i));
            }
            lines.add(line);
        }
        lines.add(text("status.recent"));
        for (var deed : WuxiaRules.migrate(journey).getRecentList()) {
            lines.add(text("deed." + deed.getReason(), signed(deed.getDelta())));
        }
        return lines;
    }

    /** 席次存档：从第五席往上逐席是哪天胜了谁坐上的，老档折算的另标。 */
    private static Component ladder(WuxiaJourney journey) {
        var line = text("status.ladder");
        var climbs = journey.getLadder().getClimbsList();
        if (climbs.isEmpty()) {
            return line.append(text("seat.0"));
        }
        for (int i = 0; i < climbs.size(); i++) {
            var climb = climbs.get(i);
            if (i > 0) {
                line.append(text("status.ladder.separator"));
            }
            var name = text("name." + climb.getHolder());
            line.append(climb.getReckoned() || climb.getDay() < 0
                    ? text("status.climb.reckoned", text("seat." + climb.getSeat()), name)
                    : text("status.climb", text("seat." + climb.getSeat()), name, climb.getDay() + 1));
        }
        return line;
    }

    /** 往上约谁、在哪：已有人应约的写方向步数（从本人脚下算），还没人来的说一声。 */
    private static Component upward(ServerPlayer player, WuxiaJourney journey) {
        var next = WuxiaRules.nextSeat(journey);
        if (next.isEmpty()) {
            return text("status.next.top");
        }
        var master = next.get();
        var seat = text("seat." + master.seat);
        var name = text("name." + master.key);
        if (!master.receiving) {
            return text("status.next.absent", seat, name);
        }
        Component where = switch (master) {
            case GUAN_BOSHENG -> text("status.where", text("site." + master.site),
                    WuxiaHall.direction(player.level(), player.blockPosition()));
            case JIANG_ZHAOYAN -> text("status.where", text("site." + master.site),
                    WuxiaTerrace.GROUND.direction(player.level(), player.blockPosition()));
            case FEI_TINGCHAO -> text("status.where", text("site." + master.site),
                    WuxiaRiver.GROUND.direction(player.level(), player.blockPosition()));
            case YE_TINGJIANG -> text("status.where", text("site." + master.site), QingjiangFerry.get(player.level())
                    .site().<Component>map(site -> Component.literal(JianghuPlan.bearing(player.blockPosition(),
                            site.at(QingjiangFerry.TOP)) + JianghuPlan.paces(player.blockPosition(),
                            site.at(QingjiangFerry.TOP)))).orElseGet(() -> text("side.unknown")));
            default -> text("site." + master.site);
        };
        return text("status.next", seat, name, where);
    }

    static String signed(int value) {
        return WuxiaRules.signed(value);
    }

    private static void speak(Mob actor, ServerPlayer player, Component line) {
        HumanoidSpeech.SPOKE.invoker().spoke(actor, player, line);
    }

    /**
     * 开局入账：取向那一笔；重生归来紧跟着再记一笔早年旧账（用户 12-05 勾定开局品德 −20）。
     * 测试和村钟选项走同一个入口。
     */
    static Optional<WuxiaJourney> start(ServerPlayer player, WuxiaJourney journey, Path path, int aptitude) {
        var started = WuxiaRules.start(journey, path, aptitude);
        boolean reborn = Origins.chosen(player).filter(origin -> origin.id().toString().equals(OriginGoals.REBORN))
                .isPresent();
        return reborn ? started.map(opened -> WuxiaRules.rebornPast(opened).orElse(opened)) : started;
    }

    private static void narrate(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(text(key, args).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }
}
