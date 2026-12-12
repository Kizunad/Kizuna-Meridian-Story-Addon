package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.RumorRules.Renown;
import dev.kizuna.meridian.story.server.RumorRules.Side;
import java.util.List;
import java.util.Optional;

/**
 * 告示牌上关于玩家的那张榜文：名气到一档才有，好名声是表彰、招揽，坏名声是告诫、悬赏，毁誉参半的另有一种。
 * 榜文是官面说法，比传言准：写上去的词就是江湖上真在传的、最重的那两个，不换词、不夸大。只算数，不碰世界。
 */
public final class BoardRules {
    /** 每种榜文有几种写法；同一人同一种榜文看到的总是同一种写法。 */
    public static final int VARIANTS = 2;
    private static final int WORDS = 2;

    private BoardRules() { }

    public enum Kind {
        /** 侠义：招揽。 */
        INVITE("invite"),
        /** 偏正：表彰。 */
        COMMEND("commend"),
        /** 毁誉参半：两种说法并陈，请乡里各自分辨。 */
        DISPUTED("disputed"),
        /** 偏邪：告诫。 */
        WARNING("warning"),
        /** 邪极：悬赏。 */
        BOUNTY("bounty");

        public final String key;

        Kind(String key) {
            this.key = key;
        }
    }

    /** 一张榜文：哪一种、第几种写法、写上去的一两个词（毁誉参半时一褒一贬）。 */
    public record Notice(Kind kind, int variant, List<String> words) {
        public Notice {
            words = List.copyOf(words);
        }
    }

    /** 没有名气就没有榜文。seed 与传言纸、江湖窗同一个，三处说的是同一批词。 */
    public static Optional<Notice> notice(Renown renown, long seed) {
        if (renown.fame() == 0) {
            return Optional.empty();
        }
        var kind = switch (renown.band()) {
            case CHIVALROUS -> Kind.INVITE;
            case UPRIGHT -> Kind.COMMEND;
            case NEUTRAL -> Kind.DISPUTED;
            case CROOKED -> Kind.WARNING;
            case RUTHLESS -> Kind.BOUNTY;
        };
        var all = RumorRules.words(renown, seed);
        var praise = all.stream().filter(word -> word.side() == Side.PRAISE).map(RumorRules.Word::id).toList();
        var blame = all.stream().filter(word -> word.side() == Side.BLAME).map(RumorRules.Word::id).toList();
        var words = switch (kind) {
            case INVITE, COMMEND -> praise.isEmpty() ? blame : praise;
            case WARNING, BOUNTY -> blame.isEmpty() ? praise : blame;
            case DISPUTED -> List.of(praise.getFirst(), blame.getFirst());
        };
        int variant = 1 + (int) Math.floorMod(seed, (long) VARIANTS);
        return Optional.of(new Notice(kind, variant, words.subList(0, Math.min(WORDS, words.size()))));
    }
}
