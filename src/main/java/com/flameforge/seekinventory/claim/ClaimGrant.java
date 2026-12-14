package com.flameforge.seekinventory.claim;

/**
 * @author Tany天炎
 */
public class ClaimGrant {

    private final String playerName;

    private final String grantType;

    // 由 ClaimManager 锁住本对象读写，外部不要直接改
    private int remaining;

    private final int total;

    private final String granter;

    private final long createdAt;

    private final long expireAt;

    public ClaimGrant(String playerName, String grantType, int remaining, int total,
                      String granter, long createdAt, long expireAt) {
        this.playerName = playerName;
        this.grantType = grantType;
        this.remaining = remaining;
        this.total = total;
        this.granter = granter;
        this.createdAt = createdAt;
        this.expireAt = expireAt;
    }

    public boolean isExpired() {
        return System.currentTimeMillis() / 1000L >= expireAt;
    }

    public synchronized boolean isUsable() {
        return remaining > 0 && !isExpired();
    }

    public long getRemainingSeconds() {
        long left = expireAt - System.currentTimeMillis() / 1000L;
        return Math.max(0L, left);
    }

    public String getPlayerName() {
        return playerName;
    }

    public String getGrantType() {
        return grantType;
    }

    public synchronized int getRemaining() {
        return remaining;
    }

    synchronized void setRemaining(int remaining) {
        this.remaining = remaining;
    }

    public int getTotal() {
        return total;
    }

    public String getGranter() {
        return granter;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getExpireAt() {
        return expireAt;
    }
}
