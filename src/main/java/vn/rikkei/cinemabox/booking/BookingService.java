package vn.rikkei.cinemabox.booking;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.InvalidStateException;
import vn.rikkei.cinemabox.common.NotEnoughSeatsException;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Đặt vé an toàn khi nhiều người đặt cùng lúc.
 *
 * <p>Toàn bộ việc đặt vé nằm trong MỘT transaction. Bước đầu tiên là khoá dòng suất chiếu
 * (SELECT ... FOR UPDATE). Vì khoá được giữ tới khi commit, các request cùng suất chiếu
 * buộc phải chạy tuần tự: kiểm tra ghế và trừ ghế không thể chen ngang nhau nên không thể
 * bán vượt số ghế.
 *
 * <p>Nếu thanh toán bị từ chối, PaymentFailedException thoát khỏi transaction khiến
 * transaction rollback: phần trừ ghế (và vé nếu đã chèn) đều bị huỷ, dữ liệu trở về như cũ.
 */
@Service
public class BookingService {

    private static final String CONFIRMED = "CONFIRMED";
    private static final String CANCELLED = "CANCELLED";
    private static final String GOLD = "GOLD";

    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final CustomerRepository customerRepository;
    private final PaymentGateway paymentGateway;

    public BookingService(BookingRepository bookingRepository,
                          ShowtimeRepository showtimeRepository,
                          CustomerRepository customerRepository,
                          PaymentGateway paymentGateway) {
        this.bookingRepository = bookingRepository;
        this.showtimeRepository = showtimeRepository;
        this.customerRepository = customerRepository;
        this.paymentGateway = paymentGateway;
    }

    @Transactional
    public BookingResponse create(BookingRequest request) {
        Customer customer = customerRepository.findById(request.customerId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy khách hàng id=" + request.customerId()));

        // Khoá suất chiếu: từ đây tới khi commit, request khác cùng suất phải chờ.
        Showtime showtime = showtimeRepository.findByIdForUpdate(request.showtimeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu id=" + request.showtimeId()));

        int quantity = request.quantity();
        if (showtime.getAvailableSeats() < quantity) {
            throw new NotEnoughSeatsException(
                    "Suất chiếu id=" + showtime.getId() + " chỉ còn " + showtime.getAvailableSeats() + " ghế");
        }

        long totalAmount = calculateTotal(showtime.getPrice(), quantity, customer.getMemberLevel());

        // Giữ ghế trước khi thanh toán. Nếu thanh toán lỗi, transaction rollback sẽ trả ghế lại.
        showtime.setAvailableSeats(showtime.getAvailableSeats() - quantity);

        String paymentRef = paymentGateway.charge(customer.getId(), totalAmount);

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setShowtime(showtime);
        booking.setQuantity(quantity);
        booking.setTotalAmount(totalAmount);
        booking.setStatus(CONFIRMED);
        booking.setPaymentRef(paymentRef);

        return BookingResponse.from(bookingRepository.save(booking));
    }

    @Transactional
    public BookingResponse cancel(Long id) {
        Booking booking = bookingRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + id));

        if (!CONFIRMED.equals(booking.getStatus())) {
            throw new InvalidStateException(
                    "Chỉ huỷ được vé CONFIRMED, vé id=" + id + " đang ở trạng thái " + booking.getStatus());
        }

        Showtime showtime = booking.getShowtime();
        showtime.setAvailableSeats(showtime.getAvailableSeats() + booking.getQuantity());
        booking.setStatus(CANCELLED);

        return BookingResponse.from(booking);
    }

    /** Giá vé × số vé; khách GOLD giảm 10%, làm tròn xuống tới đồng. */
    private long calculateTotal(long pricePerTicket, int quantity, String memberLevel) {
        long total = pricePerTicket * quantity;
        if (GOLD.equals(memberLevel)) {
            total = total * 90 / 100;
        }
        return total;
    }
}
