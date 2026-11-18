package com.resort.shared;

/** 会员状态，与 api-contract.md §1.4 一致。EXPIRED 后不再打 9 折。 */
public enum MembershipStatus {
    ACTIVE,
    EXPIRED,
    NONE
}
