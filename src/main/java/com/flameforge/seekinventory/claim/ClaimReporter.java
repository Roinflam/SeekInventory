package com.flameforge.seekinventory.claim;

import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.config.DataManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import pers.tany.yukinoaapi.interfacepart.other.IString;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @author Tany天炎
 */
public class ClaimReporter {

    private final SeekInventory plugin;

    // SimpleDateFormat 不是线程安全的，只在主线程或单个异步任务里用
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    public static final String REPORT_PERMISSION = "si.claim.report";

    public ClaimReporter(SeekInventory plugin) {
        this.plugin = plugin;
    }

    public void registerListener() {
        Bukkit.getPluginManager().registerEvents(new JoinListener(), plugin);
    }

    public void submit(final ClaimLog log) {
        // 关服时（比如玩家被踢触发关界面）调度任务会抛 IllegalPluginAccessException，只能同步写库，日志不能丢
        if (!plugin.isEnabled()) {
            plugin.getClaimManager().insertLog(log);
            return;
        }

        IScheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                final long id = plugin.getClaimManager().insertLog(log);
                if (id < 0) {
                    return;
                }

                final String message = buildMessage(log);

                // 发消息要回主线程
                IScheduler.runGlobal(plugin, new Runnable() {
                    @Override
                    public void run() {
                        List<Player> admins = getOnlineAdmins();
                        if (admins.isEmpty()) {
                            // 没有在线管理员：reported 保持 0，等管理员上线补发
                            return;
                        }
                        for (Player admin : admins) {
                            admin.sendMessage(IString.color(message));
                        }
                        final List<Long> ids = new ArrayList<>();
                        ids.add(id);
                        IScheduler.runAsync(plugin, new Runnable() {
                            @Override
                            public void run() {
                                plugin.getClaimManager().markReported(ids);
                            }
                        });
                    }
                });
            }
        });
    }

    public void deliverPending(final Player admin) {
        IScheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                final List<ClaimLog> pending = plugin.getClaimManager().getUnreportedLogs();
                if (pending.isEmpty()) {
                    return;
                }

                final List<String> messages = new ArrayList<>();
                final List<Long> ids = new ArrayList<>();
                for (ClaimLog log : pending) {
                    messages.add(buildMessage(log));
                    ids.add(log.getId());
                }

                IScheduler.runAtEntity(plugin, admin, new Runnable() {
                    @Override
                    public void run() {
                        if (!admin.isOnline()) {
                            return;
                        }

                        Map<String, String> ph = new HashMap<>();
                        ph.put("count", String.valueOf(messages.size()));
                        admin.sendMessage(IString.color(
                                plugin.getLanguageManager().getMessage("claim.report-pending-header", ph)));

                        for (String message : messages) {
                            admin.sendMessage(IString.color(message));
                        }

                        IScheduler.runAsync(plugin, new Runnable() {
                            @Override
                            public void run() {
                                plugin.getClaimManager().markReported(ids);
                            }
                        });
                    }
                });
            }
        });
    }

    private String buildMessage(ClaimLog log) {
        Map<String, String> ph = new HashMap<>();
        ph.put("player", log.getPlayerName());
        ph.put("type", getTypeDisplay(log.getGrantType()));
        ph.put("snapshot", dateFormat.format(new Date(log.getSnapshotTime() * 1000L)));
        ph.put("time", dateFormat.format(new Date(log.getClaimedAt() * 1000L)));
        ph.put("count", String.valueOf(log.getItemCount()));
        ph.put("items", log.getItemSummary());
        ph.put("remaining", String.valueOf(log.getRemainingAfter()));
        return plugin.getLanguageManager().getMessage("claim.report-line", ph);
    }

    public String getTypeDisplay(String type) {
        if (DataManager.TYPE_INVENTORY.equals(type)) {
            return plugin.getLanguageManager().getMessage("snapshot.type-inventory");
        }
        if (DataManager.TYPE_ENDERCHEST.equals(type)) {
            return plugin.getLanguageManager().getMessage("snapshot.type-enderchest");
        }
        return plugin.getLanguageManager().getMessage("snapshot.type-curios");
    }

    private List<Player> getOnlineAdmins() {
        List<Player> admins = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isOp() || player.hasPermission(REPORT_PERMISSION)) {
                admins.add(player);
            }
        }
        return admins;
    }

    private class JoinListener implements Listener {

        @EventHandler
        public void onPlayerJoin(PlayerJoinEvent evt) {
            final Player player = evt.getPlayer();
            if (!player.isOp() && !player.hasPermission(REPORT_PERMISSION)) {
                return;
            }

            // 延迟 3 秒，免得和登录流程里的其他消息混在一起
            IScheduler.runAtEntityLater(plugin, player, new Runnable() {
                @Override
                public void run() {
                    if (player.isOnline()) {
                        deliverPending(player);
                    }
                }
            }, 60L);
        }
    }
}
