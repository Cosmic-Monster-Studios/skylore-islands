package com.skylore.islands.client.cutscene;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skylore.islands.SkyloreIslands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.jetbrains.annotations.Nullable;

import java.io.Reader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The species looks the Skylore origins screen mod ships (seven per species: a full skin, glowing pixels and
 * 3D parts such as caps, horns and antennae). They are read straight from that mod's resources, so it isn't a
 * dependency: without it the crew keep their placeholder skins.
 */
public final class CrewLooks {
    private static final String NAMESPACE = "skylore_origins_screen";

    public enum Bone { HEAD, BODY, RIGHT_ARM, LEFT_ARM }

    /** Boxes that hang off one bone and are drawn the same way. */
    public record Part(Bone bone, boolean glow, ModelPart part) {}

    public record Look(String variant, ResourceLocation skin, @Nullable ResourceLocation glow,
                       ResourceLocation partsTexture, List<Part> parts) {}

    private CrewLooks() {}

    /** Picks one look at random for each species that has any. */
    public static Map<String, Look> roll(Collection<String> species, RandomSource random) {
        ResourceManager manager = Minecraft.getInstance().getResourceManager();
        Map<String, Look> looks = new HashMap<>();
        for (String id : species) {
            List<ResourceLocation> files = new ArrayList<>(manager.listResources("species/" + id,
                    file -> file.getNamespace().equals(NAMESPACE) && file.getPath().endsWith(".json")).keySet());
            files.sort(null);
            // A look that won't load is passed over for another, so one bad file doesn't cost the species its skin.
            while (!files.isEmpty()) {
                ResourceLocation file = files.remove(random.nextInt(files.size()));
                String name = file.getPath().substring(file.getPath().lastIndexOf('/') + 1, file.getPath().length() - 5);
                try {
                    looks.put(id, load(manager, file, id, name));
                    break;
                } catch (Exception e) {
                    SkyloreIslands.LOGGER.warn("Couldn't load the crew look {}/{}", id, name, e);
                }
            }
        }
        return looks;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NAMESPACE, path);
    }

    private static Look load(ResourceManager manager, ResourceLocation file, String species, String variant) throws Exception {
        String textures = "textures/species/" + species + "/" + variant;
        ResourceLocation skin = id(textures + "_full.png");
        if (manager.getResource(skin).isEmpty()) {
            throw new IllegalStateException("no full skin");
        }
        Resource resource = manager.getResourceOrThrow(file);
        JsonObject json;
        try (Reader reader = resource.openAsReader()) {
            json = JsonParser.parseReader(reader).getAsJsonObject();
        }
        JsonArray size = GsonHelper.getAsJsonArray(json, "texture_size");
        float texW = size.get(0).getAsFloat();
        float texH = size.get(1).getAsFloat();

        // Boxes on the same bone and drawn the same way become one part; a turned box is a child part of its
        // own, rotating around its pivot.
        Map<String, List<ModelPart.Cube>> straight = new LinkedHashMap<>();
        Map<String, Map<String, ModelPart>> turned = new LinkedHashMap<>();
        for (JsonElement element : GsonHelper.getAsJsonArray(json, "boxes")) {
            JsonObject box = element.getAsJsonObject();
            String key = GsonHelper.getAsString(box, "bone") + "|" + GsonHelper.getAsBoolean(box, "glow", false);
            straight.computeIfAbsent(key, k -> new ArrayList<>());
            JsonArray origin = GsonHelper.getAsJsonArray(box, "origin");
            JsonArray dims = GsonHelper.getAsJsonArray(box, "size");
            JsonArray uv = GsonHelper.getAsJsonArray(box, "uv");
            float inflate = GsonHelper.getAsFloat(box, "inflate", 0.0F);
            boolean rotated = box.has("rotation");
            float px = 0.0F;
            float py = 0.0F;
            float pz = 0.0F;
            if (rotated) {
                JsonArray pivot = GsonHelper.getAsJsonArray(box, "pivot");
                px = pivot.get(0).getAsFloat();
                py = pivot.get(1).getAsFloat();
                pz = pivot.get(2).getAsFloat();
            }
            ModelPart.Cube cube = new ModelPart.Cube(uv.get(0).getAsInt(), uv.get(1).getAsInt(),
                    origin.get(0).getAsFloat() - px, origin.get(1).getAsFloat() - py, origin.get(2).getAsFloat() - pz,
                    dims.get(0).getAsFloat(), dims.get(1).getAsFloat(), dims.get(2).getAsFloat(),
                    inflate, inflate, inflate, false, texW, texH, EnumSet.allOf(Direction.class));
            if (rotated) {
                JsonArray rotation = GsonHelper.getAsJsonArray(box, "rotation");
                ModelPart child = new ModelPart(List.of(cube), Map.of());
                child.setPos(px, py, pz);
                child.setRotation(rotation.get(0).getAsFloat() * Mth.DEG_TO_RAD,
                        rotation.get(1).getAsFloat() * Mth.DEG_TO_RAD, rotation.get(2).getAsFloat() * Mth.DEG_TO_RAD);
                Map<String, ModelPart> children = turned.computeIfAbsent(key, k -> new LinkedHashMap<>());
                children.put("turned_" + children.size(), child);
            } else {
                straight.get(key).add(cube);
            }
        }
        List<Part> parts = new ArrayList<>();
        for (Map.Entry<String, List<ModelPart.Cube>> entry : straight.entrySet()) {
            String[] key = entry.getKey().split("\\|");
            Bone bone = switch (key[0]) {
                case "head" -> Bone.HEAD;
                case "body" -> Bone.BODY;
                case "right_arm" -> Bone.RIGHT_ARM;
                case "left_arm" -> Bone.LEFT_ARM;
                default -> throw new IllegalStateException("unknown bone " + key[0]);
            };
            parts.add(new Part(bone, Boolean.parseBoolean(key[1]),
                    new ModelPart(entry.getValue(), turned.getOrDefault(entry.getKey(), Map.of()))));
        }
        ResourceLocation glow = id(textures + "_glow_full.png");
        return new Look(variant, skin,
                GsonHelper.getAsBoolean(json, "has_glow", false) && manager.getResource(glow).isPresent() ? glow : null,
                id(textures + "_parts.png"), List.copyOf(parts));
    }
}
