package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.ambient.EnvSample;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.BiomeDictionary;

import java.util.List;
import java.util.Locale;

/**
 * 1.7.10 环境选曲采样器：将当前客户端世界状态映射为共享层 {@link EnvSample}。
 */
public final class AmbientProbe {

    private AmbientProbe() {
    }

    public static AmbientProbe of(Minecraft client) {
        if (client == null || client.thePlayer == null || client.theWorld == null) {
            return null;
        }
        return new AmbientProbe();
    }

    public static EnvSample captureOrNull(Minecraft client) {
        AmbientProbe probe = of(client);
        return probe == null ? null : probe.capture();
    }

    @SuppressWarnings("unchecked")
    public EnvSample capture() {
        EnvSample f = new EnvSample();
        Minecraft client = Minecraft.getMinecraft();
        if (client == null || client.thePlayer == null || client.theWorld == null) {
            return f;
        }
        World world = client.theWorld;
        int px = MathHelper.floor_double(client.thePlayer.posX);
        int py = MathHelper.floor_double(client.thePlayer.boundingBox != null
                ? client.thePlayer.boundingBox.minY : client.thePlayer.posY - 1.62);
        int pz = MathHelper.floor_double(client.thePlayer.posZ);

        // 1. 维度
        int dimId = world.provider != null ? world.provider.dimensionId : 0;
        f.dimension = dimId == -1 ? 1 : (dimId == 1 ? 2 : 0);

        // 2. 群系（优先 Forge BiomeDictionary，再按名称回退）
        try {
            BiomeGenBase biome = world.getBiomeGenForCoords(px, pz);
            if (biome != null) {
                String name = biome.biomeName != null
                        ? biome.biomeName.toLowerCase(Locale.ROOT).replace(' ', '_')
                        : "unknown";
                f.biomeKeyPath = name;
                f.biomeForest = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.FOREST)
                        || name.contains("forest") || name.contains("woods") || name.contains("taiga");
                f.biomeOcean = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.OCEAN)
                        || name.contains("ocean");
                f.biomeRiver = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.RIVER)
                        || name.contains("river");
                f.biomeMountain = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.MOUNTAIN)
                        || BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.HILLS)
                        || name.contains("mountain") || name.contains("hill") || name.contains("alps");
                f.biomeJungle = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.JUNGLE)
                        || name.contains("jungle");
                f.biomeBeach = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.BEACH)
                        || name.contains("beach") || name.contains("shore");
                f.biomePlains = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.PLAINS)
                        || name.contains("plains") || name.contains("meadow") || name.contains("prairie");
                f.biomeDesert = BiomeDictionary.isBiomeOfType(biome, BiomeDictionary.Type.SANDY)
                        || name.contains("desert") || name.contains("dunes");
            }
        } catch (Throwable ignored) {
        }

        // 3. 方块线索
        f.blockClue = sniffBlockClue(world, px, py, pz);

        // 4. Y
        f.y = client.thePlayer.boundingBox != null
                ? client.thePlayer.boundingBox.minY : client.thePlayer.posY - 1.62;

        // 5. 光照
        try {
            f.lightLevel = world.getBlockLightValue(px, Math.max(0, Math.min(255, py)), pz);
        } catch (Throwable ignored) {
        }

        // 6-8. 16 格盒内生物计数
        try {
            AxisAlignedBB box = AxisAlignedBB.getBoundingBox(
                    px - 16.0, py - 16.0, pz - 16.0,
                    px + 16.0, py + 16.0, pz + 16.0);
            List<EntityLivingBase> entities = world.getEntitiesWithinAABB(EntityLivingBase.class, box);
            if (entities != null) {
                for (EntityLivingBase e : entities) {
                    if (e == null || !e.isEntityAlive() || e == client.thePlayer) {
                        continue;
                    }
                    if (e instanceof IMob) {
                        f.enemyCount++;
                    } else if (e instanceof EntityVillager) {
                        f.villagerCount++;
                    } else if (e instanceof EntityAnimal) {
                        f.neutralCount++;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 9-11. 天色与天气
        try {
            f.skyLightLevel = Math.max(0f, 15f - world.skylightSubtracted);
            f.timeOfDay = Math.floorMod(world.getWorldTime(), 24000L);
            f.raining = world.isRaining();
            f.thundering = world.isThundering();
        } catch (Throwable ignored) {
        }

        // 12. 开阔度
        f.openness = computeOpenness(world, px, py, pz);

        // 13. 血量
        try {
            float maxH = client.thePlayer.getMaxHealth();
            f.healthPct = maxH > 0f ? client.thePlayer.getHealth() / maxH : 1f;
        } catch (Throwable ignored) {
        }

        // 14. 水中
        f.inWater = client.thePlayer.isInWater()
                || client.thePlayer.isInsideOfMaterial(Material.water);

        // 15. 室内
        f.inBuilding = computeInBuilding(world, px, py, pz);

        return f;
    }

    private static int sniffBlockClue(World world, int cx, int cy, int cz) {
        for (int dy : new int[]{-1, 0, 2, 3}) {
            int y = cy + dy;
            if (y < 0 || y > 255) continue;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Block b;
                    try {
                        b = world.getBlock(cx + dx, y, cz + dz);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (b == null || b == Blocks.air) continue;
                    if (b == Blocks.stonebrick || b == Blocks.monster_egg) {
                        return 3; // 要塞（石砖）
                    }
                    if (b == Blocks.crafting_table || b == Blocks.furnace
                            || b == Blocks.lit_furnace || b == Blocks.bookshelf
                            || b == Blocks.anvil || b == Blocks.brewing_stand) {
                        return 5; // 村庄 / 工坊
                    }
                }
            }
        }
        return 0;
    }

    private static float computeOpenness(World world, int cx, int cy, int cz) {
        int total = 0;
        int open = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 2; dy <= 6; dy++) {
                    int y = cy + dy;
                    total++;
                    if (y < 0 || y > 255 || isOpenAt(world, cx + dx, y, cz + dz)) {
                        open++;
                    }
                }
            }
        }
        return total == 0 ? 1f : (float) open / total;
    }

    private static boolean isOpenAt(World world, int x, int y, int z) {
        try {
            Block b = world.getBlock(x, y, z);
            return b == null || b.isAir(world, x, y, z) || !b.isOpaqueCube();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean computeInBuilding(World world, int cx, int cy, int cz) {
        int headY = cy + 1;
        if (!blockedWithin(world, cx, headY, cz, 0, 1, 0, 6)) {
            return false;
        }
        int walls = 0;
        if (blockedWithin(world, cx, headY, cz, 0, 0, -1, 5)) walls++;
        if (blockedWithin(world, cx, headY, cz, 0, 0, 1, 5)) walls++;
        if (blockedWithin(world, cx, headY, cz, 1, 0, 0, 5)) walls++;
        if (blockedWithin(world, cx, headY, cz, -1, 0, 0, 5)) walls++;
        return walls >= 3;
    }

    private static boolean blockedWithin(World world, int ox, int oy, int oz,
                                         int sx, int sy, int sz, int maxSteps) {
        for (int i = 1; i <= maxSteps; i++) {
            int x = ox + sx * i;
            int y = oy + sy * i;
            int z = oz + sz * i;
            if (y < 0 || y > 255) return false;
            try {
                Block b = world.getBlock(x, y, z);
                if (b != null && !b.isAir(world, x, y, z) && b.isOpaqueCube()) {
                    return true;
                }
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }
}
