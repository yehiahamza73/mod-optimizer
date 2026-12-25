package com.example.modmanager.mixin;

import com.example.modmanager.LiveDataMods;
import net.fabricmc.fabric.impl.resource.pack.ModPackResourcesUtil;
import net.minecraft.server.packs.repository.Pack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

/** Fabric forces every mod data pack on; remove the ones switched off with /mod. */
@Mixin(value = ModPackResourcesUtil.class, remap = false)
public abstract class ModPacksMixin {
    @Inject(method = "refreshAutoEnabledPacks", at = @At("TAIL"))
    private static void modmanager$removeSwitchedOff(List<Pack> enabled, Map<String, Pack> all, CallbackInfo ci) {
        enabled.removeIf(pack -> LiveDataMods.isOff(pack.getId()));
    }
}
