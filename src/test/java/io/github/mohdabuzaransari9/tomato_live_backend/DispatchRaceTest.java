package io.github.mohdabuzaransari9.tomato_live_backend;

import io.github.mohdabuzaransari9.tomato_live_backend.entities.Customer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Offer;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Order;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Restaurant;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.Rider;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.User;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OfferStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.OrderStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.PaymentStatus;
import io.github.mohdabuzaransari9.tomato_live_backend.entities.enums.Role;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.CustomerRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OfferRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.OrderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.PaymentRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RestaurantRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.RiderRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.repositories.UserRepository;
import io.github.mohdabuzaransari9.tomato_live_backend.services.DispatchService;
import io.github.mohdabuzaransari9.tomato_live_backend.services.OrderService;
import io.github.mohdabuzaransari9.tomato_live_backend.services.RiderService;
import io.github.mohdabuzaransari9.tomato_live_backend.utils.GeometryUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Point;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@TestPropertySource(properties = "dispatch.worker.enabled=false")
class DispatchRaceTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private RestaurantRepository restaurantRepository;

    @Autowired
    private RiderRepository riderRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @BeforeEach
    void cleanDatabase() {
        // Background dispatch workers from other test contexts may create a fresh
        // offer between deletes; retry until the tables are actually empty.
        for (int attempt = 0; attempt < 10; attempt++) {
            try {
                offerRepository.deleteAll();
                paymentRepository.deleteAll();
                orderRepository.deleteAll();
                riderRepository.deleteAll();
                restaurantRepository.deleteAll();
                customerRepository.deleteAll();
                userRepository.deleteAll();
                return;
            } catch (org.springframework.dao.DataIntegrityViolationException ex) {
                if (attempt == 9) {
                    throw ex;
                }
            }
        }
    }

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private RiderService riderService;

    @Autowired
    private OrderService orderService;

    private User saveUser(Role role) {
        return userRepository.save(User.builder()
                .name("Test " + role)
                .email("dispatch-" + UUID.randomUUID() + "@example.com")
                .passwordHash("test")
                .roles(Set.of(role))
                .build());
    }

    private record Setup(User riderUser, Rider rider, Order order) {
    }

    private Setup setupReadyOrderWithRider(double lat, double lng) {
        Point point = GeometryUtil.createPoint(lat, lng);
        User customerUser = saveUser(Role.CUSTOMER);
        Customer customer = customerRepository.save(Customer.builder().user(customerUser).build());
        User restaurantUser = saveUser(Role.RESTAURANT);
        Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                .user(restaurantUser).name("Test Restaurant").location(point).open(true).build());
        User riderUser = saveUser(Role.RIDER);
        Rider rider = riderRepository.save(Rider.builder()
                .user(riderUser)
                .currentLocation(point)
                .lastLocationAt(Instant.now())
                .capacity(2)
                .available(true)
                .build());
        Order order = orderRepository.save(Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .status(OrderStatus.READY)
                .paymentStatus(PaymentStatus.SUCCEEDED)
                .deliveryLocation(point)
                .total(new BigDecimal("250"))
                .idempotencyKey("dispatch-test-" + UUID.randomUUID())
                .build());
        return new Setup(riderUser, rider, order);
    }

    @Test
    void dispatchCreatesSingleOfferForNearestRider() {
        Setup setup = setupReadyOrderWithRider(28.61, 77.20);

        dispatchService.dispatchReadyOrders();

        List<Offer> offers = offerRepository.findByRiderAndStatusOrderByExpiresAtAsc(setup.rider(), OfferStatus.PENDING)
                .stream().filter(offer -> offer.getOrder().getId().equals(setup.order().getId())).toList();
        assertEquals(1, offers.size());

        dispatchService.dispatchReadyOrders();
        List<Offer> offersAfterSecondRun = offerRepository
                .findByRiderAndStatusOrderByExpiresAtAsc(setup.rider(), OfferStatus.PENDING)
                .stream().filter(offer -> offer.getOrder().getId().equals(setup.order().getId())).toList();
        assertEquals(1, offersAfterSecondRun.size());
    }

    @Test
    void expiredOfferAllowsReofferToSameRider() {
        Setup setup = setupReadyOrderWithRider(30.00, 79.00);
        offerRepository.save(Offer.builder()
                .order(setup.order())
                .rider(setup.rider())
                .status(OfferStatus.EXPIRED)
                .expiresAt(Instant.now().minusSeconds(10))
                .build());

        dispatchService.dispatchReadyOrders();

        List<Offer> pending = offerRepository.findByRiderAndStatusOrderByExpiresAtAsc(setup.rider(), OfferStatus.PENDING)
                .stream().filter(offer -> offer.getOrder().getId().equals(setup.order().getId())).toList();
        assertEquals(1, pending.size());
    }

    @Test
    void expiredOfferMovesToNextRiderBeforeReofferingSameRider() {
        Setup setup = setupReadyOrderWithRider(31.00, 81.00);
        User secondRiderUser = saveUser(Role.RIDER);
        Rider secondRider = riderRepository.save(Rider.builder()
                .user(secondRiderUser)
                .currentLocation(setup.rider().getCurrentLocation())
                .lastLocationAt(Instant.now())
                .capacity(2)
                .available(true)
                .build());
        offerRepository.save(Offer.builder()
                .order(setup.order())
                .rider(setup.rider())
                .status(OfferStatus.EXPIRED)
                .expiresAt(Instant.now().minusSeconds(10))
                .build());

        dispatchService.dispatchReadyOrders();

        List<Offer> pendingForOrder = offerRepository.findByRiderAndStatusOrderByExpiresAtAsc(secondRider, OfferStatus.PENDING)
                .stream().filter(offer -> offer.getOrder().getId().equals(setup.order().getId())).toList();
        assertEquals(1, pendingForOrder.size());
    }

    @Test
    void parallelAcceptHasExactlyOneWinner() throws Exception {
        Setup setup = setupReadyOrderWithRider(29.00, 78.00);
        Offer offer = offerRepository.save(Offer.builder()
                .order(setup.order())
                .rider(setup.rider())
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build());

        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();
        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    start.await();
                    riderService.acceptOffer(setup.rider().getId(), offer.getId(), setup.riderUser());
                    successes.incrementAndGet();
                } catch (Exception ex) {
                    failures.incrementAndGet();
                }
            });
        }
        start.countDown();
        executor.shutdown();
        assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));

        assertEquals(1, successes.get());
        assertEquals(threads - 1, failures.get());

        Order reloadedOrder = orderRepository.findById(setup.order().getId()).orElseThrow();
        assertEquals(setup.rider().getId(), reloadedOrder.getAssignedRider().getId());
        Offer reloadedOffer = offerRepository.findById(offer.getId()).orElseThrow();
        assertEquals(OfferStatus.ACCEPTED, reloadedOffer.getStatus());
    }

    @Test
    void cancellingOrderClearsPendingOffers() {
        Setup setup = setupReadyOrderWithRider(30.50, 80.50);
        offerRepository.save(Offer.builder()
                .order(setup.order())
                .rider(setup.rider())
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build());

        User adminUser = saveUser(Role.ADMIN);
        orderService.updateStatus(setup.order().getId(), "CANCELLED", adminUser);

        assertTrue(offerRepository.findByOrderAndStatus(setup.order(), OfferStatus.PENDING).isEmpty());
    }

    @Test
    void acceptingOfferClearsOtherPendingOffersForOrder() {
        Setup setup = setupReadyOrderWithRider(30.75, 80.75);
        User secondRiderUser = saveUser(Role.RIDER);
        Rider secondRider = riderRepository.save(Rider.builder()
                .user(secondRiderUser)
                .currentLocation(setup.rider().getCurrentLocation())
                .lastLocationAt(Instant.now())
                .capacity(2)
                .available(true)
                .build());
        Offer acceptedOffer = offerRepository.save(Offer.builder()
                .order(setup.order())
                .rider(setup.rider())
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build());
        offerRepository.save(Offer.builder()
                .order(setup.order())
                .rider(secondRider)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build());

        riderService.acceptOffer(setup.rider().getId(), acceptedOffer.getId(), setup.riderUser());

        assertTrue(offerRepository.findByOrderAndStatus(setup.order(), OfferStatus.PENDING).isEmpty());
    }
}
