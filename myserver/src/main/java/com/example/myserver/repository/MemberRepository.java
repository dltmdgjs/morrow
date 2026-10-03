package com.example.myserver.repository;
import com.example.myserver.domain.member.Member;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
public interface MemberRepository extends JpaRepository<Member,Long> {
 boolean existsByEmail(String email);
 boolean existsByEmailAndIdNot(String email, Long id);
 Optional<Member> findByEmail(String email);

 @Lock(LockModeType.PESSIMISTIC_WRITE)
 @Query("select member from Member member where member.id = :id")
 Optional<Member> findByIdForUpdate(@Param("id") Long id);
}
