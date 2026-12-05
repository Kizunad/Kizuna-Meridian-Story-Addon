package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.protocol.pb.CrisisMessages.RaidReceipt;
import dev.kizuna.meridian.humanoid.protocol.pb.CrisisMessages.RaidWatch;
import dev.kizuna.meridian.humanoid.server.CrisisRecords;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Claim;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.LineState;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.server.StoryLine;
import dev.kizuna.meridian.story.server.StoryLine.Trigger;
import dev.kizuna.meridian.story.server.StoryProgress;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

final class StoryRaids {
    private static final String PREFIX = "meridian_story|";
    private final StoryStore store;

    StoryRaids(StoryStore store) {
        this.store = store;
    }

    static boolean hasWatch(ServerPlayer player) {
        return CrisisEncounters.current(player).stream().flatMap(record -> record.getWatchesMap().keySet().stream())
                .anyMatch(key -> key.startsWith(PREFIX));
    }

    void tick(ServerPlayer player, StoryStore.View view, Map<String, StoryLine> lines) {
        Set<String> watched = new HashSet<>();
        lines.forEach((id, line) -> {
            LineState state = view.progress().getLinesMap().get(id);
            if (state == null || !line.eligible(view.facts().origin()) || !state.getEnding().isEmpty()) {
                return;
            }
            var chapter = line.chapters().get(state.getChapter());
            if (chapter == null) {
                return;
            }
            for (Trigger trigger : chapter.on()) {
                if (trigger.raid() != null) {
                    var wait = new Wait(id, state, trigger);
                    observe(player, view, wait, chapter, watched);
                }
            }
        });
        for (String key : view.crisis().getWatchesMap().keySet()) {
            if (key.startsWith(PREFIX) && !watched.contains(key)) {
                CrisisEncounters.cancel(player, key);
            }
        }
        // 只在章节提交后清理旧回执；删除定义时保留，恢复同 ID 后可接着走。
        view.crisis().getReceiptsMap().forEach((key, receipt) -> {
            String[] parts = key.split("[|]", -1);
            if (parts.length == KEY_PARTS && key.startsWith(PREFIX) && lines.containsKey(parts[1])) {
                LineState state = view.progress().getLinesMap().get(parts[1]);
                var definition = lines.get(parts[1]);
                if (state != null && definition.chapters().containsKey(state.getChapter())
                        && (state.getLastEncounter() >= receipt.getEncounter()
                        || !Long.toString(state.getRevision()).equals(parts[3]))) {
                    CrisisEncounters.acknowledge(player, key, receipt);
                }
            }
        });
    }

    private static final int KEY_PARTS = 5;

    private record Wait(String line, LineState state, Trigger trigger) {
        String key() {
            return PREFIX + line + "|" + state.getChapter() + "|" + state.getRevision() + "|" + trigger.id();
        }
    }

    private void observe(ServerPlayer player, StoryStore.View view, Wait wait, StoryLine.Chapter chapter,
                         Set<String> watched) {
        String key = wait.key();
        RaidReceipt receipt = view.crisis().getReceiptsMap().get(key);
        var raid = wait.trigger().raid();
        if (receipt != null) {
            if (!matchesScene(view, wait, receipt)) {
                return;
            }
            if (receipt.getRoad() != (raid.source() == StoryLine.Source.ROAD)
                    || !receipt.getPlayer().equals(player.getStringUUID()) || !receipt.getParty().equals(raid.party())
                    || !receipt.getFeud().equals(raid.feud()) || !wait.trigger().branches().containsKey(
                            receipt.getOutcome())) {
                return;
            }
            consume(player, wait, receipt);
        } else if (chapter.ready(view.facts(), wait.state())) {
            watched.add(key);
            var request = RaidWatch.newBuilder()
                    .setRoad(raid.source() == StoryLine.Source.ROAD)
                    .setFeud(raid.feud())
                    .setParty(raid.party())
                    .build();
            CrisisEncounters.watch(player, key, request);
        }
    }

    private static boolean matchesScene(StoryStore.View view, Wait wait, RaidReceipt receipt) {
        if (!wait.line().equals(FateRoad.LINE) || !receipt.getOutcome().equals("win")) {
            return true;
        }
        var fate = view.progress().getFate();
        if (receipt.getParty().equals(FateRoad.HIRED)) {
            return fate.getHired().equals(receipt.getLeader()) && fate.getRequest() == receipt.getRoadRequest();
        }
        return fate.getActor().equals(receipt.getLeader());
    }

    private void consume(ServerPlayer player, Wait wait, RaidReceipt receipt) {
        var branch = wait.trigger().branches().get(receipt.getOutcome());
        boolean committed = store.change(player, current -> advance(current, wait, receipt, branch));
        if (!committed) {
            return;
        }
        if (!branch.actions().letter().isEmpty() && branch.actions().delivery() == StoryLine.Delivery.LEADER_FALL) {
            var source = claim(wait, receipt);
            var letter = new StoryLetters(player.getStringUUID(), wait.line(), branch.actions().letter(), source);
            letter.drop(player);
        }
        if (!branch.actions().scroll().isEmpty()) {
            dropScroll(player, wait, receipt, branch.actions());
        }
        CrisisEncounters.acknowledge(player, wait.key(), receipt);
    }

    private static Progress advance(StoryStore.View current, Wait wait, RaidReceipt receipt, StoryLine.Branch branch) {
        Progress progress = current.progress();
        LineState state = progress.getLinesMap().get(wait.line());
        if (!wait.state().equals(state) || state.getLastEncounter() >= receipt.getEncounter()
                || !receipt.equals(current.crisis().getReceiptsMap().get(wait.key()))) {
            return progress;
        }
        // 生人写宿主失败时内存中也有回执；等同一场收场在身体可重读，才取得章节的领取权。
        var saved = CrisisRecords.read(current.body());
        if (!receipt.equals(saved.getReceiptsMap().get(wait.key()))) {
            return progress;
        }
        var next = StoryProgress.advance(state, receipt.getOutcome(), branch, receipt.getOnlineTicks()).toBuilder()
                .setLastEncounter(receipt.getEncounter());
        if (!branch.actions().letter().isEmpty()) {
            var source = claim(wait, receipt);
            if (branch.actions().delivery() == StoryLine.Delivery.OWNER) {
                var gift = source.toBuilder().setAwaitingDelivery(true /* awaitingDelivery */).build();
                next.putClaims(branch.actions().letter(), gift);
            } else {
                next.putClaims(branch.actions().letter(), source);
            }
        }
        return progress.toBuilder().putLines(wait.line(), next.build()).build();
    }

    /**
     * 头目倒下处落一卷：章节推进已经落档，同一张回执不会再走到这里。只有本人拣得起；那一块没载入就直接放进本人背包。
     * 池还空着（那部书还没出）就不落。
     */
    private static void dropScroll(ServerPlayer player, Wait wait, RaidReceipt receipt, StoryLine.Actions actions) {
        var pool = TagKey.create(Registries.ITEM, Identifier.parse(actions.scroll()));
        var scroll = StoryScrolls.pick(pool, StoryScrolls.seed(player.getStringUUID() + "/" + wait.line() + "#"
                + receipt.getEncounter(), actions.scroll()));
        if (scroll.isEmpty()) {
            return;
        }
        var stack = new ItemStack(scroll.get());
        var fall = receipt.getFall();
        var dimension = ResourceKey.create(Registries.DIMENSION, Identifier.parse(fall.getDimension()));
        var level = player.level().getServer().getLevel(dimension);
        if (level != null && level.hasChunkAt(BlockPos.containing(fall.getX(), fall.getY(), fall.getZ()))) {
            var dropped = new ItemEntity(level, fall.getX(), fall.getY(), fall.getZ(), stack, 0, 0, 0);
            dropped.setTarget(player.getUUID());
            dropped.setUnlimitedLifetime();
            level.addFreshEntity(dropped);
        } else {
            StoryScrolls.give(player, stack);
        }
        StoryChat.narrate(player, actions.scrollLine());
    }

    private static Claim claim(Wait wait, RaidReceipt receipt) {
        var fall = receipt.getFall();
        return Claim.newBuilder()
                .setChapter(wait.state().getChapter())
                .setEncounter(receipt.getEncounter())
                .setDimension(fall.getDimension())
                .setX(fall.getX())
                .setY(fall.getY())
                .setZ(fall.getZ())
                .build();
    }
}
