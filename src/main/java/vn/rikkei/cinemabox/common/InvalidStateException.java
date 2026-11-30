package vn.rikkei.cinemabox.common;

/** Thao tác không hợp lệ với trạng thái hiện tại (ví dụ huỷ vé không ở CONFIRMED). 409 INVALID_STATE. */
public class InvalidStateException extends RuntimeException {

    public InvalidStateException(String message) {
        super(message);
    }
}
