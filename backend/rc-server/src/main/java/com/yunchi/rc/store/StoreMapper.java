package com.yunchi.rc.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface StoreMapper {

    int insert(StoreRecord store);

    StoreRecord findByStoreNo(@Param("storeNo") String storeNo);

    int updateByStoreNo(StoreRecord store);

    int deleteByStoreNo(@Param("storeNo") String storeNo);

    List<StoreRecord> findEnabledByCityCode(@Param("cityCode") String cityCode);
}
