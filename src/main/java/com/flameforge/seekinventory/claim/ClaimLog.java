package com.flameforge.seekinventory.claim;

/**
 * @author Tany天炎
 */
public class ClaimLog {

    private final long id;

    private final String playerName;

    private final String grantType;

    private final long snapshotId;

    private final long snapshotTime;

    private final String itemSummary;

    private final int itemCount;

    private final int remainingAfter;

    private final long claimedAt;

    public ClaimLog(long id, String playerName, String grantType, long snapshotId, long snapshotTime,
                    String itemSummary, int itemCount, int remainingAfter, long claimedAt) {
        this.id = id;
        this.playerName = playerName;
        this.grantType = grantType;
        this.snapshotId = snapshotId;
        this.snapshotTime = snapshotTime;
        this.itemSummary = itemSummary;
        this.itemCount = itemCount;
        this.remainingAfter = remainingAfter;
        this.claimedAt = claimedAt;
    }

    public long getId() {
        return id;
    }

    public String getPlayerName() {
        return playerName;
    }

    public String getGrantType() {
        return grantType;
    }

    public long getSnapshotId() {
        return snapshotId;
    }

    public long getSnapshotTime() {
        return snapshotTime;
    }

    public String getItemSummary() {
        return itemSummary;
    }

    public int getItemCount() {
        return itemCount;
    }

    public int getRemainingAfter() {
        return remainingAfter;
    }

    public long getClaimedAt() {
        return claimedAt;
    }
}
