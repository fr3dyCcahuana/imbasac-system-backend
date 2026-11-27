package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.AccountsReceivablePaymentRequest;
import com.paulfernandosr.possystembackend.user.domain.*;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import org.junit.jupiter.api.*;
import java.math.BigDecimal;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountsReceivablePaymentIdentityTest {
    final AccountsReceivableRepository ar=mock(AccountsReceivableRepository.class);
    final AccountsReceivablePaymentRepository payments=mock(AccountsReceivablePaymentRepository.class);
    final CustomerAccountRepository accounts=mock(CustomerAccountRepository.class);
    final UserRepository users=mock(UserRepository.class);
    final SaleSessionControlRepository sessions=mock(SaleSessionControlRepository.class);
    final SaleSessionAccumulatorRepository totals=mock(SaleSessionAccumulatorRepository.class);
    final RegisterAccountsReceivablePaymentService service=new RegisterAccountsReceivablePaymentService(ar,payments,accounts,users,sessions,totals);
    @BeforeEach void setup() {
        when(users.findByUsername("ana")).thenReturn(Optional.of(User.builder().id(1L).username("ana").status(UserStatus.ON_REGISTER).build()));
        when(sessions.findOpenByUserId(1L)).thenReturn(OpenSaleSession.builder().id(99L).build());
        when(ar.lockById(12L)).thenReturn(AccountsReceivableRepository.LockedAr.builder().id(12L).customerId(3L).totalAmount(new BigDecimal("100")).paidAmount(new BigDecimal("20")).status("PENDIENTE").build());
    }
    @Test void returnsTheInsertedPaymentIdAndPreservesAmountsAndCashAccumulation() {
        when(payments.insert(eq(12L),any(),eq("EFECTIVO"),any(),isNull())).thenReturn(71L);
        var result=service.register(12L,AccountsReceivablePaymentRequest.builder().amount(new BigDecimal("10")).method(PaymentMethod.EFECTIVO).build(),"ana");
        assertThat(result.getPaymentId()).isEqualTo(71L);assertThat(result.getArId()).isEqualTo(12L);
        assertThat(result.getPaidAmount()).isEqualByComparingTo("30");assertThat(result.getBalanceAmount()).isEqualByComparingTo("70");
        verify(payments,times(1)).insert(eq(12L),eq(new BigDecimal("10.0000")),eq("EFECTIVO"),any(),isNull());
        verify(totals).addSaleIncomeAndDiscount(99L,new BigDecimal("10.0000"),BigDecimal.ZERO);
    }
    @Test void anExcessivePaymentStillFailsBeforeInsertingAnyMovement() {
        assertThatThrownBy(()->service.register(12L,AccountsReceivablePaymentRequest.builder().amount(new BigDecimal("1000")).method(PaymentMethod.EFECTIVO).build(),"ana"))
            .isInstanceOf(com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidReceivableException.class);
        verifyNoInteractions(payments,accounts,totals);
    }
}
