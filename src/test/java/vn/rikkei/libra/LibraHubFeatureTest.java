package vn.rikkei.libra;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.libra.book.Book;
import vn.rikkei.libra.book.BookRepository;
import vn.rikkei.libra.loan.Loan;
import vn.rikkei.libra.loan.LoanRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class LibraHubFeatureTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private LoanRepository loanRepository;

    @Test
    void suaLoiB1TimKiemTheoTenVaTacGiaKhongPhanBietHoaThuong() throws Exception {
        mvc.perform(get("/api/books").param("keyword", "holmes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].title").value(containsString("Sherlock Holmes")));

        mvc.perform(get("/api/books").param("keyword", "hawking"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].author").value("Stephen Hawking"))
                .andExpect(jsonPath("$.content[1].author").value("Stephen Hawking"));
    }

    @Test
    void suaLoiB2VaB3MuonVaTraSachDungHanVaSoBanCon() throws Exception {
        LocalDate today = LocalDate.now();
        mvc.perform(post("/api/loans")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"bookId": 1, "readerEmail": "test.reader@example.com"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.borrowedAt").value(today.toString()))
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(14).toString()));

        // Book 1 had 3 available copies; after borrow it has 2
        mvc.perform(get("/api/books/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableCopies").value(2));

        // Return loan 1 (Book 1) -> availableCopies becomes 3
        mvc.perform(post("/api/loans/1/return"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.returnedAt").value(today.toString()));

        mvc.perform(get("/api/books/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableCopies").value(3));
    }

    @Test
    void giaHanLuotMuonThanhCongVaChanCacTruongHopLoi() throws Exception {
        LocalDate today = LocalDate.now();

        // Loan 1: active, renew twice (+7 days each), 3rd time blocked with 409 RENEW_LIMIT
        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(16).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(23).toString()))
                .andExpect(jsonPath("$.renewCount").value(2));

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RENEW_LIMIT"));

        // Non-existent loan -> 404 NOT_FOUND
        mvc.perform(post("/api/loans/99999/renew"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        // Loan 3 is already returned -> 409 ALREADY_RETURNED
        mvc.perform(post("/api/loans/3/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ALREADY_RETURNED"));

        // Loan 2 is overdue -> 409 OVERDUE
        mvc.perform(post("/api/loans/2/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OVERDUE"));

        // Loan due today can still be renewed
        Book book = bookRepository.findById(3L).orElseThrow();
        Loan dueTodayLoan = new Loan();
        dueTodayLoan.setBook(book);
        dueTodayLoan.setReaderEmail("due.today@example.com");
        dueTodayLoan.setBorrowedAt(today.minusDays(14));
        dueTodayLoan.setDueDate(today);
        dueTodayLoan.setRenewCount(0);
        dueTodayLoan = loanRepository.saveAndFlush(dueTodayLoan);

        mvc.perform(post("/api/loans/" + dueTodayLoan.getId() + "/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(7).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));
    }

    @Test
    void traCuuLuotMuonBanDocTinhPhiTreHanVaLocTheoTrangThai() throws Exception {
        // an.nguyen@example.com: Loan 2 (OVERDUE, 6 days, 30000) before Loan 1 (ACTIVE, 0 days, 0)
        mvc.perform(get("/api/readers/an.nguyen@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(2))
                .andExpect(jsonPath("$[0].status").value("OVERDUE"))
                .andExpect(jsonPath("$[0].overdueDays").value(6))
                .andExpect(jsonPath("$[0].lateFee").value(30000))
                .andExpect(jsonPath("$[1].id").value(1))
                .andExpect(jsonPath("$[1].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0));

        // Filter by OVERDUE
        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "OVERDUE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(2));

        // binh.tran@example.com: Loan 3 returned 4 days late -> 20000
        mvc.perform(get("/api/readers/binh.tran@example.com/loans").param("status", "RETURNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[0].overdueDays").value(4))
                .andExpect(jsonPath("$[0].lateFee").value(20000));

        // Early return & due today checks
        LocalDate today = LocalDate.now();
        Book book = bookRepository.findById(5L).orElseThrow();
        Loan earlyReturn = new Loan();
        earlyReturn.setBook(book);
        earlyReturn.setReaderEmail("early.reader@example.com");
        earlyReturn.setBorrowedAt(today.minusDays(5));
        earlyReturn.setDueDate(today.plusDays(9));
        earlyReturn.setReturnedAt(today);
        loanRepository.saveAndFlush(earlyReturn);

        Loan dueToday = new Loan();
        dueToday.setBook(book);
        dueToday.setReaderEmail("early.reader@example.com");
        dueToday.setBorrowedAt(today.minusDays(14));
        dueToday.setDueDate(today);
        loanRepository.saveAndFlush(dueToday);

        mvc.perform(get("/api/readers/early.reader@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].overdueDays").value(0))
                .andExpect(jsonPath("$[0].lateFee").value(0))
                .andExpect(jsonPath("$[1].status").value("RETURNED"))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0));

        // Invalid status -> 400 BAD_REQUEST
        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        // Reader with no loans -> 200 []
        mvc.perform(get("/api/readers/chua.muon@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }
}
