package vn.rikkei.cinemabox.showtime;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    /**
     * Khoá dòng suất chiếu bằng SELECT ... FOR UPDATE ngay trong transaction đặt vé.
     * Mọi request đặt/huỷ vé cùng một suất chiếu phải xếp hàng tại đây, nhờ vậy
     * bước kiểm tra và bước trừ ghế không thể chạy xen kẽ nhau (chống bán vượt ghế).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Showtime s where s.id = :id")
    Optional<Showtime> findByIdForUpdate(@Param("id") Long id);
}
