package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.mixin.ChunkMapAccessor;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * 在主线程上看区块，绝不停下来等。
 * 原版 {@code ServerChunkCache} 的 {@code getChunk(…, false)} 和 {@code getChunkFuture} 在主线程上调都会等：
 * 区块已有加载票、还没生成到要的那一步时，它们停在 {@code managedBlock} 里直到生成完。新世界头一回进人，
 * 四周整圈区块都是这个状态，生成线程又忙，一等就是几秒到几十秒。
 */
final class ChunkPeek {
    private ChunkPeek() { }

    /** 已经备到 status 就给出来；不在内存里、或还在读盘、还在生成都给 null，不申请、不等。 */
    static ChunkAccess at(ServerLevel level, int x, int z, ChunkStatus status) {
        var holder = ((ChunkMapAccessor) level.getChunkSource().chunkMap).meridianStory$visible(ChunkPos.pack(x, z));
        return holder == null ? null : holder.getChunkIfPresentUnchecked(status);
    }

    /** 同 {@link #at}，没备好的顺带向后台申请到 status；票留 20 刻，调用的地方每刻再问就一直续着。 */
    static ChunkAccess request(ServerLevel level, int x, int z, ChunkStatus status) {
        var ready = at(level, x, z, status);
        if (ready != null) {
            return ready;
        }
        var source = level.getChunkSource();
        int needed = ChunkLevel.byStatus(status);
        source.addTicket(new Ticket(TicketType.PLAYER_SPAWN, needed), new ChunkPos(x, z));
        // 票要等原版下一次整理才生效；生效以后才排得上生成，没生效的这一次先空过。
        var holder = ((ChunkMapAccessor) source.chunkMap).meridianStory$visible(ChunkPos.pack(x, z));
        if (holder != null && holder.getTicketLevel() <= needed) {
            holder.scheduleChunkGenerationTask(status, source.chunkMap);
        }
        return null;
    }
}
