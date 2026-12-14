package com.flameforge.seekinventory.curios;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * 全部走反射：插件本体还要能用 JDK 8 编译，不能直接 import Curios、Forge、NMS 的类。
 *
 * @author Tany天炎
 */
public class CuriosHandler {

    private static Method getHandleMethod;

    private static Method asBukkitCopyMethod;

    private static Class<?> livingEntityClass;

    private static Method getCuriosInventoryMethod;

    private static Class<?> lazyOptionalClass;

    private static Method lazyOptionalResolveMethod;

    private static Method getCuriosMethod;

    private static Method handlerGetSlotsMethod;

    private static Method getStacksMethod;

    private static Method getStackInSlotMethod;

    private static Method dynamicGetSlotsMethod;

    private static boolean initialized = false;

    private static Method asNMSCopyMethod;

    private static Method setStackInSlotMethod;

    // 缺了只影响实时编辑，查看和快照照常
    private static boolean editSupported = false;

    static {
        try {
            String packageName = Bukkit.getServer().getClass().getPackage().getName();
            String[] packageParts = packageName.split("\\.");
            if (packageParts.length < 4 || packageParts[3] == null || packageParts[3].isEmpty()) {
                throw new IllegalStateException("无法识别 CraftBukkit 版本化包路径: " + packageName);
            }
            String version = packageParts[3];

            Class<?> craftPlayerClass = Class.forName(
                    "org.bukkit.craftbukkit." + version + ".entity.CraftPlayer");
            getHandleMethod = craftPlayerClass.getMethod("getHandle");

            Class<?> craftItemStackClass = Class.forName(
                    "org.bukkit.craftbukkit." + version + ".inventory.CraftItemStack");
            Class<?> nmsItemStackClass = Class.forName("net.minecraft.world.item.ItemStack");
            asBukkitCopyMethod = craftItemStackClass.getMethod("asBukkitCopy", nmsItemStackClass);

            livingEntityClass = Class.forName("net.minecraft.world.entity.LivingEntity");

            Class<?> curiosApiClass = Class.forName("top.theillusivec4.curios.api.CuriosApi");
            getCuriosInventoryMethod = curiosApiClass.getMethod("getCuriosInventory", livingEntityClass);

            // Curios 1.20.1 的 getCuriosInventory 返回的是 Forge LazyOptional，不是 JDK Optional，要 resolve() 解包
            lazyOptionalClass = Class.forName("net.minecraftforge.common.util.LazyOptional");
            lazyOptionalResolveMethod = lazyOptionalClass.getMethod("resolve");

            Class<?> itemHandlerClass = Class.forName(
                    "top.theillusivec4.curios.api.type.capability.ICuriosItemHandler");
            getCuriosMethod = itemHandlerClass.getMethod("getCurios");
            handlerGetSlotsMethod = itemHandlerClass.getMethod("getSlots");

            Class<?> stacksHandlerClass = Class.forName(
                    "top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler");
            getStacksMethod = stacksHandlerClass.getMethod("getStacks");

            Class<?> dynamicHandlerClass = Class.forName(
                    "top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler");
            // getStackInSlot / getSlots 可能声明在 Forge 父接口上，用 getMethod 才找得到
            getStackInSlotMethod = dynamicHandlerClass.getMethod("getStackInSlot", int.class);
            dynamicGetSlotsMethod = dynamicHandlerClass.getMethod("getSlots");

            initialized = true;

            try {
                asNMSCopyMethod = craftItemStackClass.getMethod("asNMSCopy", ItemStack.class);
                setStackInSlotMethod = dynamicHandlerClass.getMethod("setStackInSlot", int.class, nmsItemStackClass);
                editSupported = true;
            } catch (Throwable t) {
                editSupported = false;
                Bukkit.getLogger().warning("[SeekInventory] Curios 写回入口初始化失败，饰品栏只能查看不能编辑: "
                        + describeThrowable(t));
            }
        } catch (Throwable t) {
            initialized = false;
            Bukkit.getLogger().warning("[SeekInventory] Curios 反射初始化失败: " + describeThrowable(t));
        }
    }

    public static boolean isInitialized() {
        return initialized;
    }

    // 只取普通装备槽，不含 Cosmetic 装饰槽。顶层读取失败要抛给调用方，不能存成「饰品栏为空」；单个槽转换失败只跳过，汇总警告一次
    public static List<ItemStack> getCuriosItems(Player player) {
        validateReadContext(player);

        List<ItemStack> result = new ArrayList<>();
        try {
            Object handler = getCuriosHandler(player);

            Object curiosObj = getCuriosMethod.invoke(handler);
            if (!(curiosObj instanceof Map)) {
                throw new IllegalStateException("ICuriosItemHandler#getCurios 返回了非 Map 类型: "
                        + className(curiosObj));
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> curios = (Map<String, Object>) curiosObj;

            int failedSlots = 0;
            String firstFailure = null;

            for (Map.Entry<String, Object> entry : curios.entrySet()) {
                Object stacksHandler = entry.getValue();
                if (stacksHandler == null) {
                    continue;
                }

                Object dynamicStacks = getStacksMethod.invoke(stacksHandler);
                if (dynamicStacks == null) {
                    continue;
                }

                int slots = ((Number) dynamicGetSlotsMethod.invoke(dynamicStacks)).intValue();
                if (slots < 0) {
                    throw new IllegalStateException("Curios 槽位数量非法: " + slots
                            + "，类型=" + entry.getKey());
                }

                for (int slot = 0; slot < slots; slot++) {
                    try {
                        Object nmsStack = getStackInSlotMethod.invoke(dynamicStacks, slot);
                        if (nmsStack == null) {
                            continue;
                        }

                        ItemStack bukkitStack = (ItemStack) asBukkitCopyMethod.invoke(null, nmsStack);
                        if (bukkitStack != null
                                && bukkitStack.getType() != Material.AIR
                                && bukkitStack.getAmount() > 0) {
                            result.add(bukkitStack);
                        }
                    } catch (Exception e) {
                        failedSlots++;
                        if (firstFailure == null) {
                            firstFailure = "类型=" + entry.getKey() + ", 槽位=" + slot
                                    + ", 原因=" + describeThrowable(e);
                        }
                    }
                }
            }

            if (failedSlots > 0) {
                Bukkit.getLogger().warning("[SeekInventory] 玩家 " + player.getName()
                        + " 的 Curios 有 " + failedSlots + " 个槽位读取失败，已跳过；首次失败: "
                        + firstFailure);
            }

            return result;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("获取玩家 " + player.getName()
                    + " 的 Curios 饰品失败: " + describeThrowable(e), e);
        }
    }

    public static int getCuriosSlotCount(Player player) {
        if (player == null) {
            throw new IllegalArgumentException("player 不能为 null");
        }
        if (!initialized) {
            Bukkit.getLogger().warning("[SeekInventory] 无法统计 Curios 槽位：反射处理器未初始化");
            return 0;
        }
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getLogger().warning("[SeekInventory] 无法统计 Curios 槽位：调用发生在异步线程");
            return 0;
        }

        try {
            Object handler = getCuriosHandler(player);
            return ((Number) handlerGetSlotsMethod.invoke(handler)).intValue();
        } catch (Exception e) {
            Bukkit.getLogger().warning("[SeekInventory] 获取玩家 " + player.getName()
                    + " 的 Curios 槽位数量失败: " + describeThrowable(e));
            return 0;
        }
    }

    public static final class CurioSlot {

        private final String identifier;

        private final int index;

        private final ItemStack item;

        CurioSlot(String identifier, int index, ItemStack item) {
            this.identifier = identifier;
            this.index = index;
            this.item = item;
        }

        public String getIdentifier() {
            return identifier;
        }

        public int getIndex() {
            return index;
        }

        public ItemStack getItem() {
            return item;
        }
    }

    public static boolean isEditSupported() {
        return initialized && editSupported;
    }

    // 按类型标识排序、同类型按槽位序号排，多次读取顺序稳定，界面格子才能和槽位对上
    public static List<CurioSlot> getCurioSlots(Player player) {
        validateReadContext(player);

        List<CurioSlot> result = new ArrayList<>();
        try {
            Map<String, Object> curios = new TreeMap<>(getCuriosMap(player));
            for (Map.Entry<String, Object> entry : curios.entrySet()) {
                Object dynamicStacks = entry.getValue() == null ? null : getStacksMethod.invoke(entry.getValue());
                if (dynamicStacks == null) {
                    continue;
                }
                int slots = ((Number) dynamicGetSlotsMethod.invoke(dynamicStacks)).intValue();
                for (int slot = 0; slot < slots; slot++) {
                    ItemStack item = null;
                    Object nmsStack = getStackInSlotMethod.invoke(dynamicStacks, slot);
                    if (nmsStack != null) {
                        ItemStack bukkitStack = (ItemStack) asBukkitCopyMethod.invoke(null, nmsStack);
                        if (bukkitStack != null && bukkitStack.getType() != Material.AIR
                                && bukkitStack.getAmount() > 0) {
                            item = bukkitStack;
                        }
                    }
                    result.add(new CurioSlot(entry.getKey(), slot, item));
                }
            }
            return result;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("读取玩家 " + player.getName()
                    + " 的 Curios 槽位失败: " + describeThrowable(e), e);
        }
    }

    // 不校验这件物品能不能戴在这个槽，管理员自己把关。Curios 每 tick 比对槽位变化，会自己触发穿戴 / 卸下效果并同步客户端
    public static void setCurio(Player player, String identifier, int index, ItemStack item) {
        validateReadContext(player);
        if (!editSupported) {
            throw new IllegalStateException("Curios 写回入口未初始化");
        }

        try {
            Object stacksHandler = getCuriosMap(player).get(identifier);
            Object dynamicStacks = stacksHandler == null ? null : getStacksMethod.invoke(stacksHandler);
            if (dynamicStacks == null) {
                throw new IllegalStateException("饰品类型不存在: " + identifier);
            }
            int slots = ((Number) dynamicGetSlotsMethod.invoke(dynamicStacks)).intValue();
            if (index < 0 || index >= slots) {
                throw new IllegalStateException("饰品槽位不存在: " + identifier + "#" + index);
            }
            ItemStack source = item == null ? new ItemStack(Material.AIR) : item;
            Object nmsStack = asNMSCopyMethod.invoke(null, source);
            setStackInSlotMethod.invoke(dynamicStacks, index, nmsStack);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("写入玩家 " + player.getName()
                    + " 的 Curios 槽位失败: " + describeThrowable(e), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> getCuriosMap(Player player) throws Exception {
        Object curiosObj = getCuriosMethod.invoke(getCuriosHandler(player));
        if (!(curiosObj instanceof Map)) {
            throw new IllegalStateException("ICuriosItemHandler#getCurios 返回了非 Map 类型: "
                    + className(curiosObj));
        }
        return (Map<String, Object>) curiosObj;
    }

    private static Object getCuriosHandler(Player player) throws Exception {
        Object nmsPlayer = getHandleMethod.invoke(player);
        if (nmsPlayer == null || !livingEntityClass.isInstance(nmsPlayer)) {
            throw new IllegalStateException("无法取得有效的 NMS LivingEntity: " + className(nmsPlayer));
        }

        Object optionalObj = getCuriosInventoryMethod.invoke(null, nmsPlayer);
        Object handler = unwrapOptional(optionalObj);
        if (handler == null) {
            throw new IllegalStateException("玩家 Curios capability 不存在或尚未附加");
        }
        return handler;
    }

    private static Object unwrapOptional(Object optionalObj) throws Exception {
        if (optionalObj == null) {
            return null;
        }

        // 个别实现直接返回 JDK Optional
        if (optionalObj instanceof Optional) {
            Optional<?> optional = (Optional<?>) optionalObj;
            return optional.isPresent() ? optional.get() : null;
        }

        if (lazyOptionalClass != null && lazyOptionalClass.isInstance(optionalObj)) {
            Object resolvedObj = lazyOptionalResolveMethod.invoke(optionalObj);
            if (!(resolvedObj instanceof Optional)) {
                throw new IllegalStateException("LazyOptional#resolve 返回了非 Optional 类型: "
                        + className(resolvedObj));
            }
            Optional<?> resolved = (Optional<?>) resolvedObj;
            return resolved.isPresent() ? resolved.get() : null;
        }

        throw new IllegalStateException("CuriosApi#getCuriosInventory 返回了不支持的包装类型: "
                + optionalObj.getClass().getName());
    }

    // Curios capability、NMS 实体、CraftBukkit 物品转换都只能在主线程读，Mohist 上并发读会随机得到空快照
    private static void validateReadContext(Player player) {
        if (player == null) {
            throw new IllegalArgumentException("player 不能为 null");
        }
        if (!initialized) {
            throw new IllegalStateException("Curios 反射处理器未初始化，请查看更早的控制台错误");
        }
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("Curios capability 只能在服务器主线程读取");
        }
    }

    private static String className(Object object) {
        return object == null ? "null" : object.getClass().getName();
    }

    private static String describeThrowable(Throwable throwable) {
        if (throwable == null) {
            return "Unknown";
        }
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null || message.isEmpty()) {
            return current.getClass().getName();
        }
        return current.getClass().getName() + ": " + message;
    }
}
