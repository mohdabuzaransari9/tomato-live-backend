package io.github.mohdabuzaransari9.tomato_live_backend.dispatch;

import io.github.mohdabuzaransari9.tomato_live_backend.services.DispatchService;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OfferService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class DispatchWorker {

    private final DispatchService dispatchService;
    private final OfferService offerService;

    @Async("dispatchExecutor")
    @Scheduled(fixedDelay = 1000)
    public void pollDispatch() {
        dispatchService.dispatchReadyOrders();
    }

    @Async("dispatchExecutor")
    @Scheduled(fixedDelay = 1000)
    public void expireOffers() {
        offerService.expireOffers();
    }
}
