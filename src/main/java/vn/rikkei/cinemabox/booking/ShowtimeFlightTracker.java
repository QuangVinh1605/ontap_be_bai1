package vn.rikkei.cinemabox.booking;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Component;

/**
 * Điều phối theo dõi các giao dịch giữ ghế đang chờ cổng thanh toán (in-flight) theo từng suất chiếu.
 * Giúp request hợp lệ không bị từ chối 409 oan trong khoảng thời gian một request khác giữ tạm ghế
 * nhưng sau đó bị cổng thanh toán từ chối và hoàn trả ghế.
 */
@Component
public class ShowtimeFlightTracker {

    private final ConcurrentHashMap<Long, ShowtimeState> states = new ConcurrentHashMap<>();

    public ShowtimeState forShowtime(Long showtimeId) {
        return states.computeIfAbsent(showtimeId, id -> new ShowtimeState());
    }

    public static final class ShowtimeState {

        private final ReentrantLock lock = new ReentrantLock();
        private final Condition stateChanged = lock.newCondition();
        private int reservingThreads;
        private int chargingSeats;
        private long completionVersion;

        /** Đánh dấu bắt đầu pha giữ ghế trong DB và lấy version hoàn tất hiện tại. */
        public long beginReserve() {
            lock.lock();
            try {
                reservingThreads++;
                return completionVersion;
            } finally {
                lock.unlock();
            }
        }

        /** Kết thúc pha giữ ghế; cộng vào số ghế đang chờ thanh toán nếu giữ thành công. */
        public void endReserve(int reservedQuantity) {
            lock.lock();
            try {
                reservingThreads--;
                if (reservedQuantity > 0) {
                    chargingSeats += reservedQuantity;
                }
                if (reservingThreads == 0) {
                    stateChanged.signalAll();
                }
            } finally {
                lock.unlock();
            }
        }

        /** Báo hoàn tất bước thanh toán + chốt/hoàn ghế trong DB, đánh thức các luồng đang chờ. */
        public void finishCharge(int quantity) {
            lock.lock();
            try {
                chargingSeats = Math.max(0, chargingSeats - quantity);
                completionVersion++;
                stateChanged.signalAll();
            } finally {
                lock.unlock();
            }
        }

        /**
         * Trả về true nếu có khả năng ghế được giải phóng để thử giữ lại; false nếu chắc chắn không đủ ghế.
         */
        public boolean waitForPotentialRelease(long seenVersion, int observedAvailableSeats,
                                               int requestedQuantity, long timeoutNanos) {
            long deadline = System.nanoTime() + timeoutNanos;
            lock.lock();
            try {
                while (true) {
                    if (completionVersion != seenVersion || observedAvailableSeats >= requestedQuantity) {
                        return true;
                    }
                    if (reservingThreads == 0 && observedAvailableSeats + chargingSeats < requestedQuantity) {
                        return false;
                    }
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        return false;
                    }
                    try {
                        stateChanged.awaitNanos(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(150)));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            } finally {
                lock.unlock();
            }
        }
    }
}
