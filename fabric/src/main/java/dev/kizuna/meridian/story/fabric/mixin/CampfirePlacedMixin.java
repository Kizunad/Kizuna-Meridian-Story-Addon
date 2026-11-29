package dev.kizuna.meridian.story.fabric.mixin;

import dev.kizuna.meridian.story.fabric.RoadCamps;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Block.class)
abstract class CampfirePlacedMixin {
    // 原版放下方块成功后调 setPlacedBy，篝火没有覆写它；放的人是玩家时把这一堆认作他的宿地。
    @Inject(method = "setPlacedBy", at = @At("TAIL"))
    private void meridianStory$campfirePlaced(Level level, BlockPos pos, BlockState state,
            LivingEntity placer, ItemStack stack, CallbackInfo callback) {
        if (placer instanceof ServerPlayer player && state.is(BlockTags.CAMPFIRES)) {
            RoadCamps.placed(player, pos);
        }
    }
}
