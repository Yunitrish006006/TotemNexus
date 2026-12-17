package dev.totem.nexus.space;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResourcesBuilder;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;

final class VanillaTestBootstrap {
    private static boolean initialized;
    private VanillaTestBootstrap() { }

    static synchronized void initialize() throws Exception {
        if (initialized) return;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistryAccess.Frozen builtIn = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var minecraftJar = Bootstrap.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        try (var fs = FileSystems.newFileSystem(Path.of(minecraftJar))) {
            var pack = new VanillaPackResourcesBuilder().pushAssetPath(PackType.SERVER_DATA, fs.getPath("/data"))
                    .exposeNamespace("minecraft")
                    .build(new PackLocationInfo("vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.empty()));
            try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack.fullResources()))) {
                TagLoader.loadTagsForExistingRegistries(resources, builtIn).forEach(Registry.PendingTags::apply);
            }
        }
        var keys = builtIn.listRegistryKeys().collect(Collectors.toSet());
        HolderLookup.Provider lookup = HolderLookup.Provider.create(Stream.concat(builtIn.listRegistries(),
                VanillaRegistries.createWorldLookup().listRegistries().filter(registry -> !keys.contains(registry.key()))));
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(initializer -> initializer.apply());
        Bootstrap.validate();
        initialized = true;
    }
}
