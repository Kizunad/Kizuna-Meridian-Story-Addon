package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.SectRecord;
import java.util.List;
import java.util.Optional;

/**
 * 师门的规则：收不收、逐式授课、亲授的不外传。只算本人的师门记录，不碰世界；
 * 每个入口不受理时返回空，调用方据此判断这一下有没有真的入档。
 */
public final class SectRules {
    public static final String BAIWEI = "meridian_story:baiwei";
    /** 品德到这个数才收，掉到以下不授新式。 */
    public static final int MORALITY = 20;
    /** 一式练够要这么多领悟点。 */
    public static final int INSIGHT = 300;
    /** 一次有效练习得这么多，再加资质。 */
    public static final int INSIGHT_BASE = 50;
    /** 一个在线日至多开几式新的。 */
    public static final int LESSONS_PER_DAY = 2;
    /** 离门以后隔这么多在线日才能再拜。 */
    public static final int REJOIN_DAYS = 7;
    /** 外传坐实以后停课的在线日数。 */
    public static final int SUSPENSION_DAYS = 3;
    /** 坐实到这么多次，不再授新式。 */
    public static final int BARRED_LEAKS = 2;

    private SectRules() { }

    /** 不收、不教的缘由。 */
    public enum Refusal {
        /** 已在一家门下。 */
        TAKEN,
        /** 不在这家门下。 */
        OUTSIDER,
        /** 和师父结了仇。 */
        GRUDGE,
        /** 品德不够。 */
        MORALITY,
        /** 刚离门不久。 */
        RECENT,
        /** 外传过两回，不再授新式。 */
        BARRED,
        /** 外传不认账，先回来说清。 */
        MUST_ANSWER,
        /** 停课期间。 */
        SUSPENDED,
        /** 手上这一式还没练够。 */
        UNFINISHED,
        /** 今天开的新式够多了。 */
        TODAY,
        /** 都教完了。 */
        COMPLETE
    }

    /** 执事来问时怎么答。 */
    public enum Answer { ADMIT, LOST, DENY }

    public static boolean member(SectRecord record, String sect) {
        return !record.getSect().isEmpty() && record.getSect().equals(sect);
    }

    /** 为什么不收；收得了为空。 */
    public static Optional<Refusal> admission(SectRecord record, int morality, boolean grudge, long day) {
        if (!record.getSect().isEmpty()) {
            return Optional.of(Refusal.TAKEN);
        }
        if (grudge) {
            return Optional.of(Refusal.GRUDGE);
        }
        if (record.getLeaks() >= BARRED_LEAKS) {
            return Optional.of(Refusal.BARRED);
        }
        if (record.hasLeftDay() && day - record.getLeftDay() < REJOIN_DAYS) {
            return Optional.of(Refusal.RECENT);
        }
        return morality < MORALITY ? Optional.of(Refusal.MORALITY) : Optional.empty();
    }

    public static Optional<SectRecord> join(SectRecord record, String sect, int morality, boolean grudge, long day) {
        if (sect.isEmpty() || admission(record, morality, grudge, day).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(record.toBuilder().setSect(sect).setJoinedDay(day).clearLeftDay().build());
    }

    /** 离门：学过的、过了关的、外传的账都留着，手上没练完的一式也留着，再拜时接着练。 */
    public static Optional<SectRecord> leave(SectRecord record, String sect, long day) {
        if (!member(record, sect)) {
            return Optional.empty();
        }
        return Optional.of(record.toBuilder().clearSect().clearJoinedDay().setLeftDay(day).build());
    }

    /** 接下来该学哪一式：照书里的顺序，第一个还没过关的。 */
    public static Optional<String> next(SectRecord record, List<String> forms) {
        return forms.stream().filter(form -> !record.getPassedList().contains(form)).findFirst();
    }

    /** 此刻为什么不开新式；开得了为空。境界和经脉够不够由宿主另核。 */
    public static Optional<Refusal> lesson(SectRecord record, String sect, List<String> forms, int morality,
                                           boolean grudge, long day) {
        if (!member(record, sect)) {
            return Optional.of(Refusal.OUTSIDER);
        }
        if (grudge) {
            return Optional.of(Refusal.GRUDGE);
        }
        if (record.getMustAnswer()) {
            return Optional.of(Refusal.MUST_ANSWER);
        }
        if (day < record.getSuspendedUntil()) {
            return Optional.of(Refusal.SUSPENDED);
        }
        if (!record.getLesson().isEmpty()) {
            return Optional.of(Refusal.UNFINISHED);
        }
        if (next(record, forms).isEmpty()) {
            return Optional.of(Refusal.COMPLETE);
        }
        if (record.getLeaks() >= BARRED_LEAKS) {
            return Optional.of(Refusal.BARRED);
        }
        if (morality < MORALITY) {
            return Optional.of(Refusal.MORALITY);
        }
        return opened(record, day) >= LESSONS_PER_DAY ? Optional.of(Refusal.TODAY) : Optional.empty();
    }

    private static int opened(SectRecord record, long day) {
        return record.getLessonDay() == day ? record.getLessonsToday() : 0;
    }

    /**
     * 开下一式。known 是本人在他教之前就会这一式：不算亲授，也不占今天的数。
     * 先记这一笔，宿主再让他学会；学不会的式（境界、经脉不到）宿主在记之前就挡下。
     */
    public static Optional<SectRecord> begin(SectRecord record, String sect, List<String> forms, int morality,
                                             boolean grudge, boolean known, long day) {
        var refusal = lesson(record, sect, forms, morality, grudge, day);
        if (refusal.isPresent() && !(known && refusal.get() == Refusal.TODAY)) {
            return Optional.empty();
        }
        String form = next(record, forms).orElseThrow();
        // 上回教到一半没过关就离门的，式已经在亲授里，再开时仍算亲授。
        boolean own = known && !record.getTaughtList().contains(form);
        var next = record.toBuilder().setLesson(form).setInsight(0).setLessonKnown(own);
        if (!known) {
            next.addTaught(form).setLessonsToday(opened(record, day) + 1).setLessonDay(day);
        }
        return Optional.of(next.build());
    }

    /** 再使一遍就够了：这一遍要对着师父使，由他接下才算。 */
    public static boolean last(SectRecord record, int aptitude) {
        return !record.getLesson().isEmpty()
                && (record.getLessonKnown() || record.getInsight() + INSIGHT_BASE + aptitude >= INSIGHT);
    }

    /**
     * 使完一遍正在学的那一式。met 是这一遍真的落到师父手上（守式是架住了他）。
     * 最后一遍没落到他手上不算；停课期间、式不对都不算。
     */
    public static Optional<SectRecord> practise(SectRecord record, String sect, String form, int aptitude,
                                                boolean met, long day) {
        if (!member(record, sect) || form.isEmpty() || !record.getLesson().equals(form)
                || record.getMustAnswer() || day < record.getSuspendedUntil()) {
            return Optional.empty();
        }
        if (!last(record, aptitude)) {
            return Optional.of(record.toBuilder().setInsight(record.getInsight() + INSIGHT_BASE + aptitude).build());
        }
        if (!met) {
            return Optional.empty();
        }
        return Optional.of(record.toBuilder().addPassed(form).clearLesson().clearInsight().clearLessonKnown().build());
    }

    /** 这一卷学完、抄本还没给过：记下已给。forms 是这一卷的全部式。 */
    public static Optional<SectRecord> copy(SectRecord record, String sect, String volume, List<String> forms) {
        if (!member(record, sect) || record.getCopiesList().contains(volume)
                || !record.getPassedList().containsAll(forms)) {
            return Optional.empty();
        }
        return Optional.of(record.toBuilder().addCopies(volume).build());
    }

    /** 这一式是不是师父亲授的（离了门仍然算）。 */
    public static boolean taught(SectRecord record, String form) {
        return record.getTaughtList().contains(form);
    }

    /** 亲授的传了出去：排执事来问；已经排着的不改期。at 是最早能来的在线刻。 */
    public static Optional<SectRecord> leaked(SectRecord record, long at) {
        if (record.getStewardAt() != 0) {
            return Optional.empty();
        }
        return Optional.of(record.toBuilder().setStewardAt(Math.max(1, at)).build());
    }

    /** 答过执事：认下的停课；头一回说丢了的不罚；不认的（和第二回说丢了的）要自己回馆说清。 */
    public static Optional<SectRecord> answer(SectRecord record, Answer answer, long day) {
        if (record.getStewardAt() == 0) {
            return Optional.empty();
        }
        var next = record.toBuilder().clearStewardAt();
        if (answer == Answer.LOST && !record.getExcused()) {
            return Optional.of(next.setExcused(true /* excused */).build());
        }
        next.setLeaks(record.getLeaks() + 1);
        if (answer == Answer.ADMIT) {
            next.setSuspendedUntil(day + SUSPENSION_DAYS);
        } else {
            next.setMustAnswer(true /* mustAnswer */);
        }
        return Optional.of(next.build());
    }

    /** 回馆和师父说清：从这天起停课。 */
    public static Optional<SectRecord> own(SectRecord record, long day) {
        if (!record.getMustAnswer()) {
            return Optional.empty();
        }
        return Optional.of(record.toBuilder().clearMustAnswer().setSuspendedUntil(day + SUSPENSION_DAYS).build());
    }
}
