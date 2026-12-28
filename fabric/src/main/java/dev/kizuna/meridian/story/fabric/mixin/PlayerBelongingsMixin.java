package dev.kizuna.meridian.story.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kizuna.meridian.story.fabric.LeftBelongings;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/** 玩家死后掉东西那一步：不掉的先取出来，掉完放回。 */
@Mixin(Player.class)
abstract class PlayerBelongingsMixin {
    @WrapMethod(method = "dropEquipment")
    private void meridianStory$keepTokens(ServerLevel level, Operation<Void> original) {
        if (!((Object) this instanceof ServerPlayer player)) {
            original.call(level);
            return;
        }
        var kept = LeftBelongings.before(player);
        try {
            original.call(level);
        } finally {
            LeftBelongings.restore(player, kept);
        }
    }
}
