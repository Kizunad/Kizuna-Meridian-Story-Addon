package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.notables.protocol.pb.NotableMessages.Event;
import dev.kizuna.meridian.notables.protocol.pb.NotableMessages.Relation;
import dev.kizuna.meridian.notables.server.NotableMood;
import dev.kizuna.meridian.notables.server.NotableProfile;
import dev.kizuna.meridian.notables.server.Temperament;
import dev.kizuna.meridian.story.server.JianghuGreeting;
import dev.kizuna.meridian.story.server.JianghuGreeting.Line;
import dev.kizuna.meridian.story.server.JianghuRumors;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;

/**
 * 本仓入了江湖人物册的七位：江湖榜五席、渡口账房、陈恪。怎么按世界日成长归江湖人物附属管，
 * 这里只登记他们是谁、从哪里起步，在各人到场时把账本里的成长落到身上，并在本仓已有的收场点把玩家和他之间出的事报上去：
 * 胜负、搅场、打死、结交。胜负由各场比试自己判，这里不判。
 *
 * <p>同一位人物可以有几具身体（每口村钟各一位贺灯草、每个守墓人各一位陈恪），都落自同一份账本。</p>
 */
final class StoryNotables {
    private static final String NAMESPACE = "meridian_story:";
    static final String CHEN_KE = "chen_ke";
    static final String FEI_TINGCHAO = "fei_tingchao";
    /** 寻隙三式里的错步避锋：费听潮已会另外两式，这一式排在待学。 */
    private static final String SIDE_STEP = "meridian_story:side_step";
    /** 费听潮和陈恪眼下身上的式都是四级，账本从这里记起。 */
    private static final int SEASONED = 4;
    /** 当着贺灯草或叶停桨的面把多算的证钱退了：这位当事人记这名玩家一分好。账房不在此列，那袋银子是他推过来的。 */
    static final int REFUND_FAVOR = 5;
    /** 跟叶停桨去清江渡认了船钉、听她把船是怎么漏的说完：她留了这些年的东西有人肯去看，记得重一些。 */
    static final int NAILS_FAVOR = 8;
    /** 把抄件拿到关泊声面前让他自己认，没有背着他去告：他记一分。 */
    static final int COPY_FAVOR = 5;
    /** 当着账房的面把那袋证钱收下了：他当这名玩家是拿了银子的人，记一分。 */
    static final int KEEP_FAVOR = 5;
    static final String FERRY_CLERK = "ferry_clerk";
    /** 入册的七位：榜上五席从第五席到榜首，再是账房、陈恪。 */
    static final List<String> CAST = List.of(Master.HE_DENGCAO.key, Master.YE_TINGJIANG.key, Master.GUAN_BOSHENG.key,
            Master.JIANG_ZHAOYAN.key, FEI_TINGCHAO, FERRY_CLERK, CHEN_KE);
    private static final String TEXT = "story.meridian_story.";
    /** 约战入口因为他在养伤而回绝时，回话键尾的最后一段。 */
    static final String RESTING = "resting";
    /**
     * 只给测试用：这些应约人约谁都当对方没在养伤。账本全服一份，一条用例刚把席主打败，
     * 不该让同一个服务器上不相干的用例吃回绝。
     */
    private static final Set<UUID> UNHURT = ConcurrentHashMap.newKeySet();
    /** 人人都写了的见面话。 */
    private static final Set<Line> COMMON = EnumSet.of(Line.GRUDGE, Line.RESTING, Line.SPURRED, Line.WARM);
    /** 同一名玩家同一天见同一个人，见面话只说一回：玩家 UUID 加人物键 → 说过的那个世界日。不存盘，重启以后再说一回无妨。 */
    private static final Map<String, Long> GREETED = new ConcurrentHashMap<>();

    private StoryNotables() {
        // 纯静态。
    }

    static void register() {
        // 只有费听潮和陈恪身上有学过的式；其余五位的出手是比试里的固定一击，账本先只记训练成长和名声。
        plain("he_dengcao", NotableProfile.STEADY, Temperament.YIELDING);
        plain("ye_tingjiang", NotableProfile.STEADY, Temperament.YIELDING);
        plain(FERRY_CLERK, NotableProfile.LAX, Temperament.GRUDGING);
        plain("guan_bosheng", NotableProfile.STEADY, Temperament.GRUDGING);
        plain("jiang_zhaoyan", NotableProfile.STEADY, Temperament.YIELDING);
        Notables.register(new NotableProfile(key(FEI_TINGCHAO), NotableProfile.KEEN, Temperament.YIELDING,
                Map.of(WuxiaRiver.THRUST, SEASONED, WuxiaRiver.LIFT, SEASONED), List.of(SIDE_STEP)));
        Notables.register(new NotableProfile(key(CHEN_KE), NotableProfile.KEEN, Temperament.YIELDING,
                Map.of(RivalDuel.GUARD, SEASONED), List.of()));
    }

    private static void plain(String character, int diligence, Temperament temperament) {
        Notables.register(new NotableProfile(key(character), diligence, temperament, Map.of(), List.of()));
    }

    /** 账本里的人物键：本仓的命名空间加人物键（榜上的名字、皮肤用的同一个键）。 */
    static String key(String character) {
        return NAMESPACE + character;
    }

    /** 这位人物到场了：把账本里他此刻的式、等级和训练成长落到这具身体上；只升不降，可以重复调。 */
    static void embody(Mob mob, String character) {
        Notables.embody(mob, key(character));
    }

    /**
     * 一场比试收场：应约人胜了记他败，应约人被打实了记他胜；退场和被搅不算胜负。
     * 他的身体还在场时，顺手把这一场实战练出来的经验读回账本，不等下一次定时读回。
     */
    static void settled(MinecraftServer server, String character, UUID challenger, Outcome outcome,
                        Optional<Mob> body) {
        if (outcome == Outcome.WON) {
            Notables.defeated(server, key(character), challenger);
        } else if (outcome == Outcome.STRUCK) {
            Notables.prevailed(server, key(character), challenger);
        }
        body.ifPresent(mob -> Notables.absorb(mob, key(character)));
    }

    /** 比试里场外来的一下是谁打的：是玩家才记得到人头上，野物、落石之类的为空。 */
    static Optional<UUID> meddler(Entity attacker) {
        if (attacker instanceof ServerPlayer player) {
            return Optional.of(player.getUUID());
        }
        return Optional.empty();
    }

    /** 这一场被场外的玩家搅了：记到搅场的那名玩家头上。 */
    static void disrupted(MinecraftServer server, String character, UUID meddler) {
        Notables.disrupted(server, key(character), meddler);
    }

    /** 他被打死了：凶手是玩家就记结仇；别的死法不记。 */
    static void slain(Entity actor, String character, DamageSource source) {
        if (source.getEntity() instanceof ServerPlayer killer) {
            Notables.slain(actor.level().getServer(), key(character), killer.getUUID());
        }
    }

    /** 这名玩家帮了他一把或给了他面子：好感加 favor，数由各处按这件事的分量给。 */
    static void befriended(ServerPlayer player, String character, int favor) {
        Notables.befriended(player.level().getServer(), key(character), player.getUUID(), favor);
    }

    // ---- 看得见的：传闻、近况、见面话 ----

    /** 这位人物在聊天和传闻里的名字。 */
    static MutableComponent name(String character) {
        if (character.equals(CHEN_KE)) {
            return Component.translatable(TEXT + "rival.name");
        }
        return Component.translatable(TEXT + "wuxia.name." + character);
    }

    /**
     * 今天在村钟边听得到的传闻：七位人物近一段日子在账本里记下的事，至多两条。
     * 同一个世界同一天听到的是同样的话；账本里没有事就一条也没有。有玩家刚破了境的，末尾多一条说他。
     */
    static List<Component> rumors(MinecraftServer server) {
        var items = new ArrayList<JianghuRumors.Item>();
        for (String character : CAST) {
            for (Event event : Notables.recent(server, key(character), JianghuRumors.FRESH_DAYS)) {
                kind(event).ifPresent(kind -> items.add(new JianghuRumors.Item(character, kind, event.getDay(),
                        kind == JianghuRumors.Kind.DEFEATED ? event.getSubject() : "")));
            }
        }
        long seed = server.overworld().getSeed();
        var lines = new ArrayList<Component>();
        JianghuRumors.pick(items, seed, Notables.today(server)).forEach(rumor -> lines.add(told(server, rumor)));
        Breakthroughs.rumor(server).ifPresent(lines::add);
        return lines;
    }

    /** 一条传闻的话：赢了他的人叫得出名字就说名字，有外号的带外号；叫不出的仍说「有人」。 */
    static Component told(MinecraftServer server, JianghuRumors.Rumor rumor) {
        var character = name(rumor.item().character());
        var winner = rumor.names() ? winner(server, UUID.fromString(rumor.item().other())) : Optional.<Component>empty();
        return winner.<Component>map(who -> Component.translatable(TEXT + "wuxia." + rumor.namedKey(), character, who))
                .orElseGet(() -> Component.translatable(TEXT + "wuxia." + rumor.key(), character));
    }

    /** 赢的那名玩家怎么称呼；不在线的只查得到本名，这个服务器没见过的为空。 */
    private static Optional<Component> winner(MinecraftServer server, UUID id) {
        var player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            return Optional.of(StoryFabric.nicknames.styled(player));
        }
        return server.services().nameToIdCache().get(id).map(found -> Component.literal(found.name()));
    }

    private static Optional<JianghuRumors.Kind> kind(Event event) {
        // 结交是两个人之间的事，不传。
        return switch (event.getKind()) {
            case LEVEL_UP -> Optional.of(JianghuRumors.Kind.LEVEL_UP);
            case LEARNED -> Optional.of(JianghuRumors.Kind.LEARNED);
            case DEFEATED -> Optional.of(JianghuRumors.Kind.DEFEATED);
            case PREVAILED -> Optional.of(JianghuRumors.Kind.PREVAILED);
            case SLAIN -> Optional.of(JianghuRumors.Kind.SLAIN);
            case DISRUPTED -> Optional.of(JianghuRumors.Kind.DISRUPTED);
            default -> Optional.empty();
        };
    }

    /**
     * 榜上五席眼下的近况，从榜首往下：养伤、新学一式、新近精进、输过以后加练；没有可说的人不列，五席都没有就为空。
     * 键尾是 status.news.<近况>，参数是名字。
     */
    static List<Component> news(MinecraftServer server) {
        var news = new ArrayList<Component>();
        for (Master master : Master.values()) {
            int left = restingLeft(server, master.key);
            if (left > 0) {
                // 养伤的不接比试：这一行带上从今天算起还要几日，玩家在钟边就知道哪天再去。
                news.addFirst(Component.translatable(TEXT + "wuxia.status.news.resting", name(master.key), left));
                continue;
            }
            condition(server, master.key).ifPresent(condition ->
                    news.addFirst(Component.translatable(TEXT + "wuxia.status.news." + condition, name(master.key))));
        }
        return news;
    }

    /** 他从今天算起还要养几日伤（含今天），不在养伤是 0。 */
    static int restingLeft(MinecraftServer server, String character) {
        return Notables.restingLeft(server, key(character)).orElse(0);
    }

    /** 养伤的人不接比试：这名玩家此刻来约他，他是不是正养着伤。五席的约战入口开场前都先问这个。 */
    static boolean laidUp(ServerPlayer challenger, String character) {
        return !UNHURT.contains(challenger.getUUID()) && restingLeft(challenger.level().getServer(), character) > 0;
    }

    /** 只给测试用：这名应约人往后约谁，都当对方没在养伤。 */
    static void overlookRest(UUID challenger) {
        UNHURT.add(challenger);
    }

    /** 只给测试用：撤掉 {@link #overlookRest}，这名应约人照账本吃回绝。 */
    static void regardRest(UUID challenger) {
        UNHURT.remove(challenger);
    }

    /** 养伤回绝时的手势：说话那一组里摆手的一段（PA 的 {@code gesture_talk_wave}，村民骨架播 {@code _robed} 版）。 */
    static final String WAVE_OFF = "talk_wave";

    /**
     * 约战被回绝以后调：回绝的缘由是养伤的话，他转过来对着你、收住摆着的姿态、摆一下手（不起拳架），
     * 再补一句旁白，让玩家看得出大概还要等多久，不只吃一句闭门羹。
     * refusal 是回话的键尾；别的缘由不动也不说话。
     */
    static void waitOut(ServerPlayer player, Mob actor, String character, String refusal) {
        int left = restingLeft(player.level().getServer(), character);
        if (left > 0 && (refusal.equals(RESTING) || refusal.endsWith("." + RESTING))) {
            StoryPoses.face(actor, player.position());
            StoryPoses.talk(actor);
            actor.addTag(StoryScrolls.GESTURE + WAVE_OFF);
            player.sendSystemMessage(Component.translatable(TEXT + "wuxia.resting.wait." + JianghuRumors.wait(left),
                    name(character)).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        }
    }

    private static Optional<String> condition(MinecraftServer server, String character) {
        // 养伤的那一行由 news 自己出（要带日数），这里只管其余三种。
        NotableMood mood = Notables.mood(server, key(character)).orElse(NotableMood.NORMAL);
        var recent = Notables.recent(server, key(character), JianghuGreeting.GROWN_DAYS);
        if (recent.stream().anyMatch(event -> event.getKind() == Event.Kind.LEARNED)) {
            return Optional.of("learned");
        }
        if (recent.stream().anyMatch(event -> event.getKind() == Event.Kind.LEVEL_UP)) {
            return Optional.of("improved");
        }
        if (mood == NotableMood.SPURRED) {
            return Optional.of("spurred");
        }
        return Optional.empty();
    }

    /** 这位人物写了哪几句见面话：没法和账房、陈恪闹出疙瘩（不比试、搅不了场），只有身上有式的两位说得出新近有长进。 */
    static Set<Line> written(String character) {
        var lines = EnumSet.copyOf(COMMON);
        if (!character.equals(FERRY_CLERK) && !character.equals(CHEN_KE)) {
            lines.add(Line.COLD);
        }
        if (character.equals(FEI_TINGCHAO) || character.equals(CHEN_KE)) {
            lines.add(Line.GROWN);
        }
        return lines;
    }

    /** 这名玩家此刻见到他，他先说哪一句见面话；没有该说的为空。只看账本，不管今天说没说过。 */
    static Optional<Line> manner(MinecraftServer server, String character, UUID player) {
        Relation relation = Notables.relation(server, key(character), player).orElse(Relation.getDefaultInstance());
        NotableMood mood = Notables.mood(server, key(character)).orElse(NotableMood.NORMAL);
        boolean grown = Notables.recent(server, key(character), JianghuGreeting.GROWN_DAYS).stream()
                .anyMatch(event -> event.getKind() == Event.Kind.LEARNED || event.getKind() == Event.Kind.LEVEL_UP);
        return JianghuGreeting.pick(relation.getGrudge(), relation.getFavor(), mood == NotableMood.RESTING,
                mood == NotableMood.SPURRED, grown, written(character));
    }

    /**
     * 玩家找他说话时先调这一下：照账本里他和这名玩家的账、他眼下的心境，头顶先说一句见面话，再接各处原来的对话。
     * 同一名玩家同一天见同一个人只说一回，免得每点一下都重复。
     */
    static void greet(ServerPlayer player, Mob actor, String character) {
        MinecraftServer server = player.level().getServer();
        // 这几日刚破了境的，相识的人先说这个；记着仇的照旧说仇，遮着脸的认不出来。
        var manner = manner(server, character, player.getUUID());
        var line = Breakthroughs.talked(player) && !Faces.hidden(player)
                && manner.filter(found -> found == Line.GRUDGE || found == Line.COLD).isEmpty()
                ? Optional.of("breakthrough") : manner.map(found -> found.key);
        if (line.isEmpty()) {
            return;
        }
        long today = Notables.today(server);
        Long before = GREETED.put(player.getUUID() + "/" + character, today);
        if (before != null && before == today) {
            return;
        }
        HumanoidSpeech.SPOKE.invoker().spoke(actor, player,
                Component.translatable(TEXT + "notable." + character + "." + line.get()));
    }
}
