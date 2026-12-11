package com.yunchi.rc.audit;

public enum AuditAction {
    REFUND_APPLY("REFUND_APPLY", "REFUND", true, true),
    REFUND_APPROVE("REFUND_APPROVE", "REFUND", true, true),
    REFUND_EXECUTE("REFUND_EXECUTE", "REFUND", true, true),
    DEPOSIT_DEDUCT_APPLY("DEPOSIT_DEDUCT_APPLY", "DEPOSIT_DEDUCT", true, true),
    DEPOSIT_DEDUCT_APPROVE("DEPOSIT_DEDUCT_APPROVE", "DEPOSIT_DEDUCT", true, true),
    DEPOSIT_DEDUCT_EXECUTE("DEPOSIT_DEDUCT_EXECUTE", "DEPOSIT_DEDUCT", true, true),
    ORDER_FORCE_CANCEL_APPLY("ORDER_FORCE_CANCEL_APPLY", "ORDER", true, true),
    ORDER_FORCE_CANCEL_EXECUTE("ORDER_FORCE_CANCEL_EXECUTE", "ORDER", true, true),
    ORDER_STATUS_FORCE_EXECUTE("ORDER_STATUS_FORCE_EXECUTE", "ORDER", true, true),
    PRICE_ADJUST_APPLY("PRICE_ADJUST_APPLY", "PRICE", true, true),
    PRICE_ADJUST_APPROVE("PRICE_ADJUST_APPROVE", "PRICE", true, true),
    PRICE_MANAGE_EXECUTE("PRICE_MANAGE_EXECUTE", "PRICE", true, true),
    SENSITIVE_VIEW("SENSITIVE_VIEW", "SENSITIVE", true, false),
    EMPLOYEE_MANAGE_EXECUTE("EMPLOYEE_MANAGE_EXECUTE", "EMPLOYEE", false, true),
    ROLE_MANAGE_EXECUTE("ROLE_MANAGE_EXECUTE", "ROLE", false, true),
    CONFIG_MANAGE_EXECUTE("CONFIG_MANAGE_EXECUTE", "CONFIG", true, true),
    BOOTSTRAP_ADMIN("BOOTSTRAP_ADMIN", "EMPLOYEE", false, true);

    private final String actionCode;
    private final String resourceType;
    private final boolean reasonRequired;
    private final boolean transactionRequired;

    AuditAction(String actionCode, String resourceType,
                boolean reasonRequired, boolean transactionRequired) {
        this.actionCode = actionCode;
        this.resourceType = resourceType;
        this.reasonRequired = reasonRequired;
        this.transactionRequired = transactionRequired;
    }

    public String actionCode() {
        return actionCode;
    }

    public String resourceType() {
        return resourceType;
    }

    public boolean reasonRequired() {
        return reasonRequired;
    }

    public boolean transactionRequired() {
        return transactionRequired;
    }
}
