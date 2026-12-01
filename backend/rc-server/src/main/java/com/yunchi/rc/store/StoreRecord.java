package com.yunchi.rc.store;

public record StoreRecord(
        Long id,
        String storeNo,
        String name,
        String cityCode,
        String address,
        String status,
        int version) {
}
