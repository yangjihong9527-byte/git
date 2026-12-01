package com.yunchi.rc.store;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class StoreService {
    private final StoreMapper storeMapper;

    public StoreService(StoreMapper storeMapper) {
        this.storeMapper = storeMapper;
    }

    @Transactional
    public void createStores(List<StoreRecord> stores) {
        stores.forEach(storeMapper::insert);
    }

    @Transactional(readOnly = true)
    public StoreRecord findByStoreNo(String storeNo) {
        return storeMapper.findByStoreNo(storeNo);
    }

    @Transactional
    public boolean updateStore(StoreRecord store) {
        return storeMapper.updateByStoreNo(store) == 1;
    }

    @Transactional
    public void deleteStore(String storeNo) {
        storeMapper.deleteByStoreNo(storeNo);
    }
}
