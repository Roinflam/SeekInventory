package com.flameforge.seekinventory.util;

import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;

public final class Tasks {

    private Tasks() {
    }

    // 非 Folia 上当场执行，和原来一样；Folia 上实体不归当前区域线程管时派到它自己的线程
    public static void atEntityNow(Plugin plugin, Entity entity, Runnable task) {
        if (!IScheduler.isFolia() || IScheduler.isOwnedByCurrentRegion(entity)) {
            task.run();
        } else {
            IScheduler.runAtEntity(plugin, entity, task);
        }
    }

    // 控制台身份执行指令、发全服广播这类：Folia 上只能在全局线程
    public static void globalNow(Plugin plugin, Runnable task) {
        if (IScheduler.isFolia()) {
            IScheduler.runGlobal(plugin, task);
        } else {
            task.run();
        }
    }
}
