package com.yunchi.rc.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface StoreMapper {

    List<StoreRecord> findEnabledByCityCode(@Param("cityCode") String cityCode);
}
