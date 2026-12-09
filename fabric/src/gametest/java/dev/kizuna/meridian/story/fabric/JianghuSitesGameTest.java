package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.JianghuSites;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;

/** 只读门面 {@link JianghuSites}：读出的七处、连线、路亭和存档里的布局一致，存档编解码一轮后读出来也不变。 */
public final class JianghuSitesGameTest {
    private static final long SEED = 20261130L;

    @GameTest(maxTicks = 2400)
    public void readsTheSavedLayout(GameTestHelper test) {
        var level = test.getLevel();
        var empty = JianghuSitesReader.read(new JianghuLayout());
        test.assertTrue(empty.isEmpty(), "布局没定时门面应为空");

        var result = JianghuPlan.plan(JianghuPlan.Terrain.overworld(level, SEED), BlockPos.ZERO, SEED, Optional.empty());
        var layout = new JianghuLayout();
        layout.adopt(result);
        var read = JianghuSitesReader.read(layout).orElseThrow();

        test.assertTrue(read.sites().size() == layout.nodes().size(), "七处数目 " + read.sites().size());
        for (int i = 0; i < layout.nodes().size(); i++) {
            var node = layout.nodes().get(i);
            var site = read.sites().get(i);
            test.assertTrue(site.key().equals(node.key()) && site.anchor().equals(node.anchor()),
                    "第 " + i + " 处读成 " + site + "，存档是 " + node);
            test.assertTrue(site.key().equals(JianghuSites.START) == site.bounds().isEmpty(),
                    site.key() + " 的占地 " + site.bounds());
            site.bounds().ifPresent(box -> test.assertTrue(box.isInside(new BlockPos(node.anchor().getX(),
                    box.minY(), node.anchor().getZ())), site.key() + " 的占地 " + box + " 不含中心 " + node.anchor()));
        }
        int trunks = 0;
        for (int e = 0; e < layout.edges().size(); e++) {
            var edge = layout.edges().get(e);
            var link = read.links().get(e);
            test.assertTrue(link.a() == edge.a() && link.b() == edge.b(), "连线 " + e + " 读成 " + link);
            trunks += link.trunk() ? 1 : 0;
        }
        test.assertTrue(trunks == 1, "官道主干应恰好一条，读出 " + trunks);
        long pavilions = layout.pieces().stream().filter(piece -> piece.plan.kind().equals(JianghuPlan.Piece.PAVILION))
                .count();
        test.assertTrue(read.waysides().stream().filter(side -> side.kind().equals(JianghuPlan.Piece.PAVILION)).count()
                == pavilions, "路亭数目对不上");

        var tag = JianghuLayout.CODEC.encodeStart(NbtOps.INSTANCE, layout).getOrThrow();
        var back = JianghuLayout.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        test.assertTrue(JianghuSitesReader.read(back).orElseThrow().equals(read), "存档编解码一轮后读出来变了");
        test.succeed();
    }
}
