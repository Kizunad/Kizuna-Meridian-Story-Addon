package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.fabric.MeridianCommands;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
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
import net.minecraft.world.level.block.Blocks;

/**
 * 村外一擂、一名证人：在村钟选取向与资质，钟边三位当事人按取向先后接待，贺灯草的擂约和渡口旧案的那笔证钱。
 * 选项都走原版聊天；点击只认本人最近一张邀请，服务端重核距离、期限和本人进度后才入档。
 */
final class WuxiaRoad {
    static final Identifier ACTION = Identifier.parse("meridian_story:wuxia");
    static final String PREFIX = "story.meridian_story.wuxia.";
    static final String NODE = "jianghu";
    private static final int LIFETIME = 600;
    private static final String CHALLENGE = "challenge";
    private final Map<UUID, Offer> offers = new HashMap<>();
    // 选完出身卡、等身体和剧情进度读得到再问取向的人。
    private final Set<UUID> pendingPath = new HashSet<>();
    private static final int SECOND = 20;
    final WuxiaRecord records;
    final WuxiaBout bouts;

    private enum Page { PATH, APTITUDE, TALK }

    /**
     * 一张邀请：在哪口钟或对着谁、列了哪些选项；钟前的资质页还带着刚选的取向。
     * 选完出身卡后给的那一张不在钟前，village 为空，只核期限和本人进度。
     */
    private record Offer(String nonce, Page page, WuxiaVillage village, Contact contact, Path path,
                         List<String> options, long expires) { }

    WuxiaRoad(StoryStore store) {
        records = new WuxiaRecord(store);
        bouts = new WuxiaBout(records);
    }

    void register() {
        bouts.register();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % SECOND != 0 || pendingPath.isEmpty()) {
                return;
            }
            for (UUID id : List.copyOf(pendingPath)) {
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
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> offers.clear());
    }

    void leave(ServerPlayer player) {
        pendingPath.remove(player.getUUID());
        offers.remove(player.getUUID());
        bouts.leave(player);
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
        if (!village.assemble(level)) {
            narrate(player, "no_room");
            return true;
        }
        var journey = snapshot.get().journey();
        if (journey.getPath().isEmpty()) {
            narrate(player, "ask.path");
            show(player, new Offer(nonce(), Page.PATH, village, null, null, pathKeys(), expiry(player)));
            return true;
        }
        report(player, player, journey);
        narrate(player, next(journey));
        return true;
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
        return "next.done";
    }

    /** 潜行右键钟边的当事人：没见首站时指路，见过以后各说各知道的事，再给能办的选项。 */
    void talk(ServerPlayer player, Mob actor) {
        var seat = WuxiaVillage.seat(actor);
        if (seat.isEmpty() || !near(player, actor.blockPosition()) || actor.level() != player.level()) {
            return;
        }
        var contact = seat.get().contact();
        if (contact == Contact.FIGHTER && bouts.active(player.getUUID())) {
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
        boolean decided = WuxiaRules.decided(journey, WuxiaRules.FERRY_FARE);
        boolean spoke = false;
        if (decided) {
            int morality = journey.getMorality();
            var band = Component.translatable(PREFIX + "band." + Band.of(morality).key);
            speak(actor, player, Component.translatable(PREFIX + "clue." + contact.key, player.getName(),
                    signed(morality), band));
            spoke = true;
        }
        var options = new ArrayList<String>();
        if (contact == Contact.FIGHTER) {
            spoke |= recall(player, actor, journey);
            if (WuxiaRules.challengeable(journey, contact, now.day())) {
                options.add(CHALLENGE);
                narrate(player, "terms.duel");
            }
        }
        if (!decided) {
            options.add(Fare.REFUND.act);
            options.add(Fare.KEEP.act);
            narrate(player, "fare." + contact.key);
        }
        if (!options.isEmpty()) {
            show(player, new Offer(nonce(), Page.TALK, seat.village(), contact, null, options, expiry(player)));
        } else if (!spoke) {
            speak(actor, player, Component.translatable(PREFIX + "idle." + contact.key));
        }
    }

    private static boolean recall(ServerPlayer player, Mob actor, WuxiaJourney journey) {
        // 打过一场再来，他先说上回是怎么分的胜负；占了席就说往上还有谁。
        if (journey.getSeat() != 0) {
            speak(actor, player, Component.translatable(PREFIX + "seated"));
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
        pendingPath.add(player.getUUID());
        offerPath(player);
    }

    private void offerPath(ServerPlayer player) {
        // 选卡那一刻身体和剧情进度可能还读不到，读到以前每秒再试一次。
        var snapshot = records.snapshot(player);
        if (snapshot.isEmpty()) {
            return;
        }
        pendingPath.remove(player.getUUID());
        if (!snapshot.get().journey().getPath().isEmpty()) {
            return;
        }
        narrate(player, "ask.path.origin");
        show(player, new Offer(nonce(), Page.PATH, null, null, null, pathKeys(), expiry(player)));
    }

    private static List<String> pathKeys() {
        var keys = new ArrayList<String>();
        for (Path path : Path.values()) {
            keys.add(path.key);
        }
        return keys;
    }

    private void show(ServerPlayer player, Offer offer) {
        offers.put(player.getUUID(), offer);
        var row = Component.empty();
        var options = offer.options();
        for (int index = 0; index < options.size(); index++) {
            var selection = new StoryChat.Selection(offer.nonce(), 0, index);
            String option = options.get(index);
            row.append(StoryChat.button(label(offer, option), hint(offer, option), color(offer, option), selection,
                    ACTION)).append("  ");
        }
        var later = new StoryChat.Selection(offer.nonce(), 0, StoryChat.LATER);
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
        if (offer.page() == Page.TALK && !option.equals(CHALLENGE)) {
            return ChatFormatting.GOLD;
        }
        return ChatFormatting.AQUA;
    }

    Optional<Component> choose(ServerPlayer player, StoryChat.Selection click) {
        // 只认最近一张邀请；过期、换了维度、走远或进度已变的点击一律作废。
        var offer = offers.get(player.getUUID());
        if (offer == null || !offer.nonce().equals(click.nonce())) {
            return Optional.empty();
        }
        offers.remove(player.getUUID());
        var level = player.level();
        boolean atBell = offer.village() != null;
        if (level.getGameTime() >= offer.expires() || atBell && !offer.village().present(level)) {
            return Optional.empty();
        }
        int option = click.option();
        if (option != StoryChat.LATER && (option < 0 || option >= offer.options().size())) {
            return Optional.empty();
        }
        if (offer.page() == Page.TALK) {
            return offer.village().actor(level, offer.contact())
                    .filter(actor -> near(player, actor.blockPosition()))
                    .flatMap(actor -> answer(player, actor, offer, option));
        }
        if (atBell && !near(player, offer.village().bell())) {
            return Optional.empty();
        }
        if (option == StoryChat.LATER) {
            return Optional.of(text("reply.later"));
        }
        String picked = offer.options().get(option);
        if (offer.page() == Page.PATH) {
            var path = Path.of(picked).orElseThrow();
            narrate(player, "ask.aptitude", text("path." + path.key));
            var aptitudes = WuxiaRules.APTITUDES.stream().map(String::valueOf).toList();
            show(player, new Offer(nonce(), Page.APTITUDE, offer.village(), null, path, aptitudes, expiry(player)));
            return Optional.of(Component.empty());
        }
        int aptitude = Integer.parseInt(picked);
        var path = offer.path();
        if (!records.change(player, (journey, day) -> WuxiaRules.start(journey, path, aptitude))) {
            return Optional.empty();
        }
        if (atBell) {
            offer.village().actor(level, path.first).ifPresent(actor ->
                    speak(actor, player, Component.translatable(PREFIX + "invite." + path.key)));
        }
        narrate(player, "seek." + path.key);
        return Optional.of(text("started", text("path." + path.key), aptitude));
    }

    private Optional<Component> answer(ServerPlayer player, Mob actor, Offer offer, int option) {
        if (option == StoryChat.LATER) {
            return Optional.of(text("reply.later"));
        }
        String picked = offer.options().get(option);
        if (picked.equals(CHALLENGE)) {
            var refusal = bouts.open(player, actor, offer.village());
            if (refusal.isPresent()) {
                return Optional.of(text("refuse." + refusal.get()));
            }
            speak(actor, player, Component.translatable(PREFIX + "bout.begin"));
            return Optional.of(text("begin"));
        }
        var fare = Fare.REFUND;
        if (picked.equals(Fare.KEEP.act)) {
            fare = Fare.KEEP;
        }
        var chosen = fare;
        if (!records.change(player, (journey, day) -> WuxiaRules.settle(journey, chosen))) {
            return Optional.empty();
        }
        return Optional.of(text("paid." + chosen.act));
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
        lines.add(text("status.recent"));
        for (var deed : WuxiaRules.migrate(journey).getRecentList()) {
            lines.add(text("deed." + deed.getReason(), signed(deed.getDelta())));
        }
        return lines;
    }

    static String signed(int value) {
        return WuxiaRules.signed(value);
    }

    private static void speak(Mob actor, ServerPlayer player, Component line) {
        HumanoidSpeech.SPOKE.invoker().spoke(actor, player, line);
    }

    private static void narrate(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(text(key, args).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    private static long expiry(ServerPlayer player) {
        return player.level().getGameTime() + LIFETIME;
    }

    private static String nonce() {
        return UUID.randomUUID().toString();
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }
}
