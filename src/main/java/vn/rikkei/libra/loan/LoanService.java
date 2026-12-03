package vn.rikkei.libra.loan;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.libra.book.Book;
import vn.rikkei.libra.book.BookRepository;
import vn.rikkei.libra.common.BadRequestException;
import vn.rikkei.libra.common.BusinessException;
import vn.rikkei.libra.common.ResourceNotFoundException;

@Service
@Transactional
public class LoanService {

    /** Mỗi lượt mượn được giữ sách 14 ngày. */
    public static final int LOAN_DAYS = 14;
    private static final long LATE_FEE_PER_DAY = 5000L;
    private static final Set<String> VALID_STATUSES = Set.of("ACTIVE", "OVERDUE", "RETURNED");

    private final LoanRepository loanRepository;
    private final BookRepository bookRepository;

    public LoanService(LoanRepository loanRepository, BookRepository bookRepository) {
        this.loanRepository = loanRepository;
        this.bookRepository = bookRepository;
    }

    public LoanResponse borrow(CreateLoanRequest req) {
        Book book = bookRepository.findById(req.bookId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sách id=" + req.bookId()));
        if (book.getAvailableCopies() <= 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "NO_COPY_AVAILABLE", "Sách đã được mượn hết");
        }
        book.setAvailableCopies(book.getAvailableCopies() - 1);
        Loan loan = new Loan();
        loan.setBook(book);
        loan.setReaderEmail(req.readerEmail().trim().toLowerCase());
        LocalDate today = LocalDate.now();
        loan.setBorrowedAt(today);
        loan.setDueDate(today.plusDays(LOAN_DAYS));
        return LoanResponse.from(loanRepository.save(loan));
    }

    public LoanResponse returnBook(Long loanId) {
        Loan loan = loanRepository.findById(loanId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lượt mượn id=" + loanId));
        if (loan.getReturnedAt() != null) {
            throw new BusinessException(HttpStatus.CONFLICT, "ALREADY_RETURNED", "Lượt mượn này đã trả sách");
        }
        loan.setReturnedAt(LocalDate.now());
        Book book = loan.getBook();
        book.setAvailableCopies(book.getAvailableCopies() + 1);
        return LoanResponse.from(loan);
    }

    public LoanResponse renew(Long loanId) {
        Loan loan = loanRepository.findById(loanId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lượt mượn id=" + loanId));
        if (loan.getReturnedAt() != null) {
            throw new BusinessException(HttpStatus.CONFLICT, "ALREADY_RETURNED", "Lượt mượn này đã trả sách");
        }
        if (loan.getDueDate().isBefore(LocalDate.now())) {
            throw new BusinessException(HttpStatus.CONFLICT, "OVERDUE", "Lượt mượn đã quá hạn, không thể gia hạn");
        }
        int count = loan.getRenewCount() == null ? 0 : loan.getRenewCount();
        if (count >= 2) {
            throw new BusinessException(HttpStatus.CONFLICT, "RENEW_LIMIT", "Đã đạt giới hạn 2 lần gia hạn");
        }
        loan.setDueDate(loan.getDueDate().plusDays(7));
        loan.setRenewCount(count + 1);
        return LoanResponse.from(loan);
    }

    @Transactional(readOnly = true)
    public List<ReaderLoanResponse> getReaderLoans(String email, String status) {
        String filterStatus = null;
        if (status != null && !status.isBlank()) {
            filterStatus = status.trim().toUpperCase(Locale.ROOT);
            if (!VALID_STATUSES.contains(filterStatus)) {
                throw new BadRequestException("status chỉ nhận ACTIVE, OVERDUE hoặc RETURNED");
            }
        }
        String normalizedEmail = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        LocalDate today = LocalDate.now();
        List<Loan> loans = loanRepository.findByReaderEmailOrderByDueDateAscIdAsc(normalizedEmail);
        String finalFilter = filterStatus;
        return loans.stream()
                .map(loan -> toReaderLoanResponse(loan, today))
                .filter(res -> finalFilter == null || finalFilter.equals(res.status()))
                .toList();
    }

    private ReaderLoanResponse toReaderLoanResponse(Loan loan, LocalDate today) {
        String loanStatus;
        long overdueDays;
        if (loan.getReturnedAt() != null) {
            loanStatus = "RETURNED";
            overdueDays = Math.max(0L, ChronoUnit.DAYS.between(loan.getDueDate(), loan.getReturnedAt()));
        } else if (loan.getDueDate().isBefore(today)) {
            loanStatus = "OVERDUE";
            overdueDays = ChronoUnit.DAYS.between(loan.getDueDate(), today);
        } else {
            loanStatus = "ACTIVE";
            overdueDays = 0L;
        }
        long lateFee = overdueDays * LATE_FEE_PER_DAY;
        return new ReaderLoanResponse(
                loan.getId(),
                loan.getBook().getId(),
                loan.getBook().getTitle(),
                loan.getBorrowedAt(),
                loan.getDueDate(),
                loan.getReturnedAt(),
                loan.getRenewCount(),
                loanStatus,
                overdueDays,
                lateFee);
    }
}
