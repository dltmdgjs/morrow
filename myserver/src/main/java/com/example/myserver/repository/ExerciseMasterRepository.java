package com.example.myserver.repository;

import com.example.myserver.domain.exercise.ExerciseMaster;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExerciseMasterRepository extends JpaRepository<ExerciseMaster, Long> {
    @Query("""
            select e from ExerciseMaster e
            where e.active = true
              and e.searchName like concat('%', :likeKeyword, '%') escape '!'
            order by
              case when e.searchName = :keyword then 0
                   when e.searchName like concat(:likeKeyword, '%') escape '!' then 1
                   else 2 end,
              e.searchName asc,
              e.id asc
            """)
    List<ExerciseMaster> searchActive(
            @Param("keyword") String keyword,
            @Param("likeKeyword") String likeKeyword,
            Pageable pageable);

    Optional<ExerciseMaster> findByIdAndActiveTrue(Long id);
}
