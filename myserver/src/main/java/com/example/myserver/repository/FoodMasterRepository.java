package com.example.myserver.repository;

import com.example.myserver.domain.food.FoodMaster;
import java.util.List;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FoodMasterRepository extends JpaRepository<FoodMaster, Long> {
    @Query("""
            select f from FoodMaster f
            where f.carbohydrate is not null
              and f.fat is not null
              and f.searchName like concat('%', :likeKeyword, '%') escape '!'
            order by
              case when f.searchName = :keyword then 0
                   when f.searchName like concat(:likeKeyword, '%') escape '!' then 1
                   else 2 end,
              f.searchName asc,
              f.sourceRowNumber asc,
              f.id asc
            """)
    List<FoodMaster> searchComplete(
            @Param("keyword") String keyword,
            @Param("likeKeyword") String likeKeyword,
            Pageable pageable);

    @Query("""
            select f from FoodMaster f
            where f.carbohydrate is not null
              and f.fat is not null
              and f.searchName like concat('%', :likeKeyword, '%') escape '!'
              and (f.sourceDataset <> :sourceDataset or f.sourceRowNumber not in :hiddenSourceRows)
            order by
              case when f.searchName = :keyword then 0
                   when f.searchName like concat(:likeKeyword, '%') escape '!' then 1
                   else 2 end,
              f.searchName asc,
              f.sourceRowNumber asc,
              f.id asc
            """)
    List<FoodMaster> searchCompleteReviewed(
            @Param("keyword") String keyword,
            @Param("likeKeyword") String likeKeyword,
            @Param("sourceDataset") String sourceDataset,
            @Param("hiddenSourceRows") Collection<Long> hiddenSourceRows,
            Pageable pageable);

    @Query("""
            select f from FoodMaster f
            where f.calories is not null
              and f.carbohydrate is not null
              and f.protein is not null
              and f.fat is not null
              and f.searchName in :eligibleSearchNames
            order by
              case when f.searchName = :keyword then 0 else 1 end,
              f.searchName asc,
              f.sourceRowNumber asc,
              f.id asc
            """)
    List<FoodMaster> searchPhotoComplete(
            @Param("keyword") String keyword,
            @Param("eligibleSearchNames") Collection<String> eligibleSearchNames,
            Pageable pageable);

    @Query("""
            select f from FoodMaster f
            where f.calories is not null
              and f.carbohydrate is not null
              and f.protein is not null
              and f.fat is not null
              and f.searchName in :eligibleSearchNames
              and (f.sourceDataset <> :sourceDataset or f.sourceRowNumber not in :hiddenSourceRows)
            order by
              case when f.searchName = :keyword then 0 else 1 end,
              f.searchName asc,
              f.sourceRowNumber asc,
              f.id asc
            """)
    List<FoodMaster> searchPhotoCompleteReviewed(
            @Param("keyword") String keyword,
            @Param("eligibleSearchNames") Collection<String> eligibleSearchNames,
            @Param("sourceDataset") String sourceDataset,
            @Param("hiddenSourceRows") Collection<Long> hiddenSourceRows,
            Pageable pageable);

    List<FoodMaster> findAllBySourceDatasetAndSourceRowNumberIn(
            String sourceDataset, Collection<Long> sourceRowNumbers);

    Optional<FoodMaster> findByIdAndCarbohydrateIsNotNullAndFatIsNotNull(Long id);

    List<FoodMaster> findAllByIdInAndCarbohydrateIsNotNullAndFatIsNotNull(Collection<Long> ids);

    long countBySourceDataset(String sourceDataset);
}
