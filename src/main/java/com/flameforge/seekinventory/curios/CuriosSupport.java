package com.flameforge.seekinventory.curios;

import org.bukkit.Bukkit;

/**
 * 只有 isAvailable() 为 true 时才能碰 CuriosHandler；类是延迟加载的，不调用就不会因为里面的引用抛 ClassNotFoundException。
 *
 * @author Tany天炎
 */
public class CuriosSupport {

    private static final boolean available;

    static {
        boolean found = false;
        try {
            // 纯 Bukkit / Spigot / Paper 和没装 Curios 的模组服在这里就失败
            Class.forName("top.theillusivec4.curios.api.CuriosApi");

            // CuriosHandler 要靠 LivingEntity 做反射签名和类型校验，缺了加载时会 NoClassDefFoundError
            Class.forName("net.minecraft.world.entity.LivingEntity");

            Class.forName("net.minecraft.world.item.ItemStack");

            // Paper 1.20.5+ 去掉了版本号子包，CuriosHandler 的反射会失败
            String packageName = Bukkit.getServer().getClass().getPackage().getName();
            String[] parts = packageName.split("\\.");

            if (parts.length >= 4 && parts[3] != null && !parts[3].isEmpty()) {
                String version = parts[3];

                Class.forName("org.bukkit.craftbukkit." + version + ".entity.CraftPlayer");
                Class.forName("org.bukkit.craftbukkit." + version + ".inventory.CraftItemStack");

                found = true;
            }
        } catch (Throwable t) {
            // 任何异常都当作环境不支持，静默禁用，不打日志
            found = false;
        }
        available = found;
    }

    public static boolean isAvailable() {
        return available;
    }
}