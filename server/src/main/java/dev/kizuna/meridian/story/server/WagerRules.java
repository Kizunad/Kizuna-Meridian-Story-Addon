package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaWager;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import java.util.Optional;

/**
 * 坐上榜首以后和费听潮赌剑：剑对席位。只算本人的进度消息，不碰世界；剑还在不在他手里由调用方另查。
 * 输了席位归他，本人退回第二席，照平常的约战从头打起。
 */
public final class WagerRules {
    /** 坐上榜首满这么多在线日，他才开口。 */
    public static final int SETTLED_DAYS = 3;
    /** 血掉到这个比例就认输，两边同一个数。 */
    public static final float YIELD = 0.25F;

    private WagerRules() { }

    /** 此刻能不能赌：正坐榜首、坐满了日子、今天没赌过。 */
    public static boolean ready(WuxiaJourney journey, long day) {
        if (journey.getSeat() != WuxiaRules.FIRST_SEAT || day - seatedOn(journey) < SETTLED_DAYS) {
            return false;
        }
        return !journey.getWager().hasDay() || journey.getWager().getDay() < day;
    }

    /** 坐上榜首的日子；老档查不到的算很久以前，照样能赌。 */
    private static long seatedOn(WuxiaJourney journey) {
        return journey.getLadder().getClimbsList().stream()
                .filter(climb -> climb.getSeat() == WuxiaRules.FIRST_SEAT && climb.getDay() != WuxiaRules.UNKNOWN_DAY)
                .mapToLong(climb -> climb.getDay())
                .max().orElse(Long.MIN_VALUE / 2);
    }

    /** 他当面提一回：只提一次。 */
    public static Optional<WuxiaJourney> raise(WuxiaJourney journey, long day) {
        if (!ready(journey, day) || journey.getWager().getRaised()) {
            return Optional.empty();
        }
        return Optional.of(with(journey, journey.getWager().toBuilder().setRaised(true /* raised */)));
    }

    /** 赌局收场。打输、走开都算输：席位归他，榜首那一笔从席次存档里撤掉；被人搅了只占掉今天。 */
    public static WuxiaJourney finish(WuxiaJourney journey, Outcome outcome, long day) {
        var current = WuxiaRules.ladder(journey);
        var played = with(current, current.getWager().toBuilder().setDay(day));
        if (!lost(outcome) || current.getSeat() != WuxiaRules.FIRST_SEAT) {
            return played;
        }
        var ladder = current.getLadder().toBuilder().clearClimbs();
        current.getLadder().getClimbsList().stream()
                .filter(climb -> climb.getSeat() != WuxiaRules.FIRST_SEAT)
                .forEach(ladder::addClimbs);
        var match = WuxiaMatch.newBuilder().setDay(day).setOutcome(Outcome.STRUCK.key);
        return played.toBuilder()
                .setSeat(WuxiaRules.SECOND_SEAT)
                .setLadder(ladder)
                .putMatches(Master.FEI_TINGCHAO.key, match.build())
                .build();
    }

    public static boolean lost(Outcome outcome) {
        return outcome == Outcome.STRUCK || outcome == Outcome.LEFT;
    }

    private static WuxiaJourney with(WuxiaJourney journey, WuxiaWager.Builder wager) {
        return journey.toBuilder().setWager(wager).build();
    }
}
