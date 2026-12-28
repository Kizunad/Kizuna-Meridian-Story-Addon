package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.StoryEncounterDesk;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;

/**
 * 给别的仓在路上、镇上演一段遭遇用的入口：这名玩家忙不忙、事后往品德账里入一笔、记谁欠他人情、给几个选项等他点。
 * 都只对在线玩家，只在服务端主线程调。剧情进度这一刻读不到的（还没开局、正在进服）一律答忙、不入账。
 */
public final class StoryEncounters {
    private StoryEncounters() { }

    /**
     * 往品德账里入的一笔。
     *
     * @param caseId 案号，自己仓的前缀开头，如 passersby/12；同一案号同一行为只入一次
     * @param act 做了什么，如 rescued；杀人写 slain 或 slain_xxx、killed，剧情会看当时有没有旁人看见，没人看见的不外传
     * @param delta 品德加减；0 分不入账
     * @param reason 缘由键，「江湖」窗最近几笔显示 {@code story.meridian_story.wuxia.deed.<reason>}，由入账的仓带语言文件
     * @param kind 同类键：同类同号的三个在线日内只计一次分，多出来的照样留底、分记 0；空串不受限
     */
    public record Deed(String caseId, String act, int delta, String reason, String kind) { }

    /** 聊天栏里的一个选项：按钮上的字、指上去看到的后果提示，都是语言键。 */
    public record Option(String label, String hint) { }

    /** 玩家正忙，不该再有人找上来：睡觉、开着界面、刚挨打或被盯着、来犯在场、访客或路边的事正演着，或剧情进度读不到。 */
    public static boolean busy(ServerPlayer player) {
        return StoryEncounterDesk.busy(player);
    }

    /**
     * 刚选完出身的那一问（这一趟为了什么）还没了结。选项在聊天里，整屏界面一弹就盖住了，要弹的先等它了结。
     * 出身刚选定的那一刻这里可能还没轮到问，从下一刻起问才准。
     */
    public static boolean asking(ServerPlayer player) {
        return StoryEncounterDesk.asking(player);
    }

    /** 玩家到此刻的在线刻；读不到为空。排「隔几个在线日」用它。 */
    public static OptionalLong online(ServerPlayer player) {
        return StoryEncounterDesk.online(player);
    }

    /** 外人眼里玩家此刻的品德，−100 到 +100：没传开的坏事不算；遮着脸认不出来的、读不到的为 0。 */
    public static int morality(ServerPlayer player) {
        return StoryEncounterDesk.morality(player);
    }

    /**
     * 外人说得出他做过的最近一件大事：缘由键，取值见
     * {@link dev.kizuna.meridian.story.server.RumorRules#DEEDS}；没有为空。没传开的坏事不在里头，遮着脸时也为空。
     */
    public static Optional<String> talkedOf(ServerPlayer player) {
        return StoryEncounterDesk.talkedOf(player);
    }

    /** 玩家此刻的名气，好事坏事都算；和 {@link dev.kizuna.meridian.story.server.FameRules.Tier} 的门槛比。遮着脸的、读不到的为 0。 */
    public static int renown(ServerPlayer player) {
        return StoryEncounterDesk.renown(player);
    }

    /** 他此刻遮着脸（面巾、夜行衣的头巾、帷帽），旁人认不出是谁：名声、通缉都不该跟着他走。 */
    public static boolean stranger(ServerPlayer player) {
        return StoryEncounterDesk.stranger(player);
    }

    /**
     * 外头正说起「一个蒙面人」做的最近一件事，其实是他：缘由键，都在
     * {@link dev.kizuna.meridian.story.server.RumorRules#DEEDS} 或别的仓记的缘由里；没有为空。说的人不知道是他。
     */
    public static Optional<String> maskedTale(ServerPlayer player) {
        return StoryEncounterDesk.maskedTale(player);
    }

    /**
     * 登记「我这里正有事占着这名玩家」。剧情自己的访客和路边的事开场前都问一遍，占着就等下一次。
     * 只在模组初始化时登记。
     */
    public static void occupying(Predicate<ServerPlayer> taken) {
        StoryEncounterDesk.occupying(taken);
    }

    /** 入一笔品德账，返回有没有新入。 */
    public static boolean book(ServerPlayer player, Deed deed) {
        return StoryEncounterDesk.book(player, deed);
    }

    /** 记一份人情：by 欠这名玩家一份。by 用自己仓的前缀，如 passersby/escort。 */
    public static boolean owe(ServerPlayer player, String by) {
        return StoryEncounterDesk.owe(player, by);
    }

    /** by 欠这名玩家几份人情。 */
    public static int favors(ServerPlayer player, String by) {
        return StoryEncounterDesk.favors(player, by);
    }

    /** 还掉一份人情；本来就不欠返回 false。 */
    public static boolean repay(ServerPlayer player, String by) {
        return StoryEncounterDesk.repay(player, by);
    }

    /**
     * 往名声访客的待来名单里送一位：到了 earliest（在线刻，见 {@link #online}）以后优先来。visitor 是访客键，
     * 现有 challenger、admirer、bounty_hunter；不认识的键、名单里已经有他返回 false。
     */
    public static boolean invite(ServerPlayer player, String visitor, long earliest, String context) {
        return StoryEncounterDesk.invite(player, visitor, earliest, context);
    }

    /**
     * 在聊天栏给一行选项，玩家点了就把第几个（从 0 数）交给 taken。一名玩家同时只有一行有效：再给一行，前一行作废；
     * 点过一次也作废。作废的按钮点了只提示过期。离得够不够近、人还在不在，由 taken 自己核对。
     */
    public static void offer(ServerPlayer player, List<Option> options, IntConsumer taken) {
        StoryEncounterDesk.offer(player, options, taken);
    }

    /** 收回还没点的那一行选项；没有就什么也不做。 */
    public static void withdraw(ServerPlayer player) {
        StoryEncounterDesk.withdraw(player);
    }
}
