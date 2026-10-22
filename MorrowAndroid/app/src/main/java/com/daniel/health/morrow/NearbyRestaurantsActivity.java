package com.daniel.health.morrow;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Rect;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.data.MapLinks;
import com.daniel.health.morrow.data.MapDisplayState;
import com.daniel.health.morrow.data.MenuSourceLinks;
import com.daniel.health.morrow.data.CurrentLocationAttempt;
import com.daniel.health.morrow.data.NearbySearchRadius;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.ConfirmSheet;
import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet;
import com.daniel.health.morrow.ui.RadiusSlider;
import com.daniel.health.morrow.ui.SwipeCardDeck;
import com.daniel.health.morrow.ui.IconButton;
import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.MapView;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.maps.model.LatLngBounds;
import com.google.android.gms.maps.model.Marker;
import com.google.android.gms.maps.model.MarkerOptions;
import com.google.android.gms.maps.model.BitmapDescriptorFactory;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import retrofit2.Call;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Explicit-consent, foreground-only discovery. Location and Places content are memory-only. */
public final class NearbyRestaurantsActivity extends AppCompatActivity {
    private static final long LOCATION_TIMEOUT_MS = 25_000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private NearbyState state;
    private HealthGateway api;
    private NearbyLocationConsent locationConsent;
    private Screen screen;
    private TextView attributionFooter;
    private ActivityResultLauncher<String[]> permissionRequest;
    private LocationManager locationManager;
    private final List<CancellationSignal> locationCancellations = new ArrayList<>();
    private final List<LocationListener> locationListeners = new ArrayList<>();
    private CurrentLocationAttempt locationAttempt;
    private Runnable locationTimeout, mapTimeout;
    private int locationGeneration;
    private boolean started, resumed;
    private MapView mapView;
    private GoogleMap map;
    private final MapDisplayState mapDisplay = new MapDisplayState(15_000);
    private boolean mapInitializationFailed, mapPositionFailed;
    private LinearLayout mapSection, cardSection;
    private SwipeCardDeck cardDeck;
    private TextView cardPosition;
    private TextView radiusSummary;
    private RadiusSlider radiusSlider;
    private IconButton refreshRestaurants;
    private ActionButton previousRestaurant, nextRestaurant;
    private final List<Marker> restaurantMarkers = new ArrayList<>();
    private FrameLayout mapContainer;
    private TextView mapStatus;
    private ActionButton mapRetry;
    private final List<RestaurantPhotoPanel> photoPanels = new ArrayList<>();
    private final ExecutorService photoDecoder = Executors.newFixedThreadPool(2);
    private ActionButton menuComparisonButton;
    private LinearLayout menuComparisonSection;
    private final List<MenuAnnotationPanel> menuAnnotations = new ArrayList<>();
    private boolean guidanceConsentPending;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        api = HealthGateway.get(this);
        state = new ViewModelProvider(this).get(NearbyState.class);
        state.attachAccount(api.memberId());
        state.aiConsented = api.hasMenuComparisonConsent();
        locationConsent = new NearbyLocationConsent(this);
        if (!state.consentInitialized) {
            state.consentInitialized = true;
            state.consented = locationConsent.isGranted();
            if (state.consented) { state.stage = Stage.READY; state.initialSearchPending = true; }
        }
        permissionRequest = registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), grants -> {
            if (state.stage != Stage.PERMISSION) return;
            if (hasLocationPermission()) {
                // Permission results can arrive before the Activity is resumed. Acquire only
                // in the foreground, once, without requiring another tap after granting.
                state.stage = Stage.READY; state.initialSearchPending = true; state.emit();
                screen.root.post(this::startPendingSearch);
            }
            else { state.stage = Stage.DENIED; state.emit(); }
        });
        screen = DesignUi.screen(this);
        // Do not allow a framework hierarchy snapshot to retain maps, coordinates or Places data.
        screen.root.setSaveEnabled(false); screen.root.setSaveFromParentEnabled(false);
        screen.scroll.setSaveEnabled(false); screen.content.setSaveEnabled(false);
        screen.scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> loadVisiblePhotos());
        screen.content.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> loadVisiblePhotos());
        screen.content.setPadding(dp(this, 24), dp(this, 16), dp(this, 24), dp(this, 88));
        attributionFooter = text(this, "Google Maps", 14, 0xFF1F1F1F, false);
        attributionFooter.setSingleLine(true); attributionFooter.setGravity(Gravity.CENTER);
        attributionFooter.setPadding(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        attributionFooter.setBackgroundColor(Color.WHITE);
        screen.root.addView(attributionFooter, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        state.changed.observe(this, ignored -> render());
        state.aiChanged.observe(this, ignored -> refreshMenuComparison());
    }

    private void render() {
        if (screen == null || isFinishing()) return;
        disposeCardDeck();
        disposePhotos();
        menuAnnotations.clear();
        if (radiusSlider != null) radiusSlider.setEnabled(false);
        radiusSlider = null;
        int oldY = screen.scroll.getScrollY();
        pauseMapTimeout();
        if (mapView != null && mapView.getParent() instanceof ViewGroup)
            ((ViewGroup) mapView.getParent()).removeView(mapView);
        mapSection = cardSection = null;
        cardPosition = null; previousRestaurant = nextRestaurant = null;
        menuComparisonButton = null;
        menuComparisonSection = null;
        mapContainer = null; mapStatus = null; mapRetry = null;
        LinearLayout page = screen.content; page.removeAllViews();
        boolean hasCards = state.stage == Stage.RESULTS && !state.result.places.isEmpty();
        IconButton back = new IconButton(this, "arrow-left", "주변 식당 닫기", this::finish);
        back.setTag("restaurant-back");
        LinearLayout header = row(this);
        header.addView(back, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.leftMargin = dp(this, 8);
        header.addView(text(this, "주변 식당", 28, INK, true), titleParams); page.addView(header);
        int shownRadius = state.stage == Stage.RESULTS ? state.requestRadiusMeters : state.radiusMeters;
        String order = state.stage == Stage.RESULTS && "PERSONALIZED_MENU_REFERENCE".equals(state.result.ranking)
                ? "확인된 메뉴 참고 순" : state.stage == Stage.RESULTS && "PERSONALIZED_MENU_CHOICES".equals(state.result.ranking)
                ? "내 기록·메뉴 참고 순" : state.stage == Stage.RESULTS && "DISCOVERY_BALANCED".equals(state.result.ranking)
                ? "거리·평점 참고 순" : state.stage == Stage.RESULTS && "MEAL_GUIDANCE_TYPES".equals(state.result.ranking)
                ? "이번 식사 선택 참고 순" : state.stage == Stage.RESULTS && "POPULARITY".equals(state.result.ranking)
                ? "Google 인기 순" : "가까운 순";
        radiusSummary = text(this, getString(R.string.nearby_radius_summary, NearbySearchRadius.label(shownRadius), order), 14, MUTED, false);
        add(page, radiusSummary, 10);
        LinearLayout radiusRow = row(this);
        radiusRow.addView(text(this, "검색 반경", 14, INK, true), new LinearLayout.LayoutParams(-2, -2));
        TextView radiusValue = text(this, NearbySearchRadius.label(state.radiusMeters), 13, BLUE, true);
        radiusValue.setTag("restaurant-radius-value");
        radiusValue.setGravity(Gravity.CENTER);
        radiusValue.setPadding(dp(this, 10), dp(this, 6), dp(this, 10), dp(this, 6));
        radiusValue.setBackground(round(this, SOFT, 10, 0));
        // The bar owns the accessible value; avoid announcing the same value twice.
        radiusValue.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams radiusValueParams = new LinearLayout.LayoutParams(-2, -2);
        radiusValueParams.leftMargin = dp(this, 8); radiusRow.addView(radiusValue, radiusValueParams);
        radiusRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        refreshRestaurants = new IconButton(this, "refresh", "현재 위치로 다시 찾기", this::requestLocation);
        refreshRestaurants.setTag("restaurant-refresh");
        refreshRestaurants.setEnabled(state.consented && !state.busy() && state.stage != Stage.UNAUTHORIZED);
        radiusRow.addView(refreshRestaurants, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        add(page, radiusRow, 14);
        radiusSlider = new RadiusSlider(this, state.radiusMeters, this::selectRadius);
        radiusSlider.setOnPreviewChanged(meters -> radiusValue.setText(NearbySearchRadius.label(meters)));
        radiusSlider.setEnabled(!state.busy() && state.stage != Stage.UNAUTHORIZED);
        add(page, radiusSlider, 2);
        if (!hasCards) add(page, text(this, "선택한 반경 안에서 식당을 찾습니다. 영양 정보는 확인된 메뉴에만 표시합니다.", 13, MUTED, false), 8);

        if (!state.consented) {
            add(page, text(this, "현재 위치를 사용할까요?", 21, INK, true), 28);
            add(page, text(this, "식당 검색을 위해 현재 위치를 한 번 확인해 서버와 Google에 전달합니다. 목표와 건강 기록은 서버 안에서 안내에 참고하며 Google에 전달하지 않습니다. 앱과 서버는 위치·검색 결과를 별도 파일이나 DB에 저장하지 않고 백그라운드에서 위치를 추적하지 않습니다. 대략적인 위치로도 이용할 수 있습니다.", 14, MUTED, false), 12);
            add(page, text(this, "이 기기에서 동의 여부만 기억합니다. 위치 사용 설정에서 언제든 해제할 수 있어요.", 12, MUTED, false), 10);
            if (!state.error.isEmpty()) add(page, text(this, state.error, 13, BLUE, false), 10);
            add(page, button(this, "동의하고 현재 위치 확인", true, () -> {
                if (!locationConsent.grant()) { state.error = "동의를 저장하지 못했어요. 다시 시도해 주세요."; render(); return; }
                state.consented = true; requestLocation();
            }), 22);
            add(page, button(this, "지금은 사용하지 않기", false, this::finish), 6);
        } else {
            if (!hasCards) add(page, text(this, stageMessage(), 14, state.stage == Stage.RESULTS ? MUTED : BLUE, false), 22);
            if (state.stage == Stage.DENIED) {
                add(page, button(this, "위치 권한 다시 요청", true, this::requestLocation), 14);
                add(page, button(this, "앱 권한 설정 열기", false, () -> openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))), 4);
            } else if (state.stage == Stage.LOCATION_OFF) {
                add(page, button(this, "기기 위치 설정 열기", true, () -> openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))), 14);
                add(page, button(this, "위치 다시 확인", false, this::requestLocation), 4);
            } else if (state.stage == Stage.UNAUTHORIZED) {
                add(page, button(this, "다시 로그인", true, () -> { startActivity(new Intent(this, AuthActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)); finish(); }), 14);
            } else if (state.stage == Stage.TIMEOUT)
                add(page, button(this, "기기 위치 설정 확인", false, () -> openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))), 14);
        }

        if (state.stage == Stage.RESULTS) {
            if (state.result.places.isEmpty()) {
                add(page, text(this, "이 범위에서 찾은 식당이 없어요", 20, INK, true), 24);
                add(page, text(this, "검색 반경을 넓히거나 Google Maps에서 직접 찾아볼 수 있어요.", 14, MUTED, false), 10);
            } else {
                // One result surface: the map and swipe cards always share the same selection.
                renderMealGuidance(page);
                mapSection = column(this);
                mapSection.setTag("restaurant-map-section");
                add(page, mapSection, 0);
                renderMap(mapSection);
                renderMenuComparison(page);
                renderRestaurantCards(page);
            }
            renderPersonalization(page);
            add(page, text(this, (state.approximate ? "대략적인 위치 기준 · " : "확인한 위치 기준 · ") + "직선 거리예요. 실제 이동 거리나 영업 여부는 다를 수 있어요.", 12, MUTED, false), 12);
            if (!state.result.attribution.isEmpty() && !"Google Maps".equals(state.result.attribution))
                add(page, text(this, state.result.attribution, 12, MUTED, false), 10);
        }
        if (!BuildConfig.MAPS_CONFIGURED) {
            add(page, text(this, "Google 지도 설정이 필요합니다", 17, INK, true), 24);
            add(page, text(this, "개발자 설정 후 앱 안 지도를 사용할 수 있습니다. 지금은 아래 버튼으로 외부 Google Maps에서 검색할 수 있습니다.", 13, MUTED, false), 10);
        }
        if (!state.externalError.isEmpty()) add(page, text(this, state.externalError, 13, BLUE, false), 16);
        add(page, button(this, "Google Maps에서 주변 식당 검색", false, () -> openMaps(MapLinks.nearbySearch())), 18);
        if (state.consented) {
            TextView settings = text(this, "위치 사용 설정", 12, MUTED, false);
            settings.setGravity(Gravity.CENTER); settings.setMinimumHeight(dp(this, 48));
            settings.setTag("restaurant-location-settings"); settings.setFocusable(true);
            settings.setOnClickListener(view -> ConfirmSheet.show(this, "위치 사용 동의",
                    "현재 위치로 식당을 검색하도록 동의한 상태입니다. 해제하면 검색 결과와 사진을 닫고, 다음 검색에서 다시 동의를 확인합니다.",
                    "동의 해제", "유지하기", false, this::revokeLocationConsent));
            add(page, settings, 2);
        }
        TextView comparisonSettings = text(this, "메뉴 비교 전송 설정", 12, MUTED, false);
        comparisonSettings.setGravity(Gravity.CENTER); comparisonSettings.setMinimumHeight(dp(this, 48));
        comparisonSettings.setTag("restaurant-menu-comparison-settings"); comparisonSettings.setFocusable(true);
        comparisonSettings.setOnClickListener(view -> showMenuComparisonSettings());
        add(page, comparisonSettings, 0);
        if (BuildConfig.MEAL_GUIDANCE_ENABLED || state.result.mealGuidance.ready()
                || "COMPARED".equals(state.result.menuPersonalization.status)) {
            TextView guidanceSettings = text(this, "식사 선택 안내 전송 설정", 12, MUTED, false);
            guidanceSettings.setGravity(Gravity.CENTER); guidanceSettings.setMinimumHeight(dp(this, 48));
            guidanceSettings.setTag("restaurant-meal-guidance-settings"); guidanceSettings.setFocusable(true);
            guidanceSettings.setOnClickListener(view -> showMealGuidanceSettings()); add(page, guidanceSettings, 0);
        }
        attributionFooter.setVisibility(state.stage == Stage.RESULTS ? View.VISIBLE : View.GONE);
        screen.scroll.post(() -> { screen.scroll.scrollTo(0, oldY); synchronizeMapVisibility(); loadVisiblePhotos(); });
    }

    private String stageMessage() {
        switch (state.stage) {
            case PERMISSION: return "위치 권한 선택을 기다리고 있어요. 대략적인 위치도 괜찮아요.";
            case LOCATING: return "현재 위치를 한 번 확인하고 있어요…";
            case SEARCHING: return "가까운 식당을 확인하고 있어요…";
            case DENIED: return "위치 권한이 없어 검색하지 않았어요. 원하면 권한을 허용하고 다시 시도해 주세요.";
            case LOCATION_OFF: return "기기의 위치 기능이 꺼져 있어요. 위치를 켠 다음 다시 확인해 주세요.";
            case TIMEOUT: return "현재 위치를 확인하지 못했어요. 기기의 위치 설정을 확인한 뒤 다시 시도해 주세요.";
            case STOPPED: return "화면을 벗어나 위치 확인을 중단했어요. 원할 때 다시 시도해 주세요.";
            case RESULTS: return "Google Maps의 장소 정보를 확인했어요.";
            case UNAUTHORIZED: return "로그인이 만료되었어요. 다시 로그인한 뒤 사용할 수 있어요.";
            case ERROR: return state.error;
            default: return "현재 위치로 주변 식당을 찾아볼 수 있어요.";
        }
    }

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void selectRadius(int meters) {
        if (!started || !resumed || state.busy() || state.stage == Stage.UNAUTHORIZED || isFinishing()) return;
        if (!state.changeRadius(meters)) return;
        // Touch movement previews locally. Only the release commits a fresh foreground search.
        // Before consent this remains a preference and must not acquire or send any location.
        if (state.consented) requestLocation();
        else if (radiusSummary != null) {
            // Keep the same focused control for repeated keyboard/TalkBack adjustments.
            // The ViewModel already holds the choice; recreation still renders that value.
            radiusSummary.setText(getString(R.string.nearby_radius_summary, NearbySearchRadius.label(meters), "가까운 순"));
        }
    }

    private void requestLocation() {
        if (!started || !resumed || isFinishing() || !state.consented || state.busy()) return;
        if (guidanceConsentPending) return;
        if (BuildConfig.MEAL_GUIDANCE_ENABLED && api.hasSession() && !api.hasMealGuidanceDecision()) {
            showMealGuidanceConsent(this::requestLocation); return;
        }
        state.discardComparison();
        state.externalError = ""; state.error = "";
        if (hasLocationPermission()) locateOnce();
        else {
            state.stage = Stage.PERMISSION; state.emit();
            permissionRequest.launch(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION});
        }
    }

    private void showMealGuidanceConsent(Runnable continueSearch) {
        if (guidanceConsentPending || !started || !resumed || !api.hasSession()) return;
        guidanceConsentPending = true;
        final long memberId = api.memberId();
        final BooleanSupplier session = api.sessionValidity();
        Runnable decline = () -> {
            guidanceConsentPending = false;
            if (!started || !resumed || isFinishing() || isDestroyed() || !session.getAsBoolean() || api.memberId() != memberId) return;
            api.declineMealGuidanceConsent(); continueSearch.run();
        };
        ConfirmSheet.show(this, "기록 기반 식사 선택 안내",
                "주변 식당에 들어오면 저장한 목표와 목표 영양 수치, 체중 목표 방향, 오늘과 최근 7일의 식사·운동 기록을 서버를 통해 OpenAI에 보내 이번 식사를 안내합니다. 식사 이름·식사 시간대·영양 요약, 운동 이름·시간·소모량, 출처가 확인된 공식 메뉴 이름과 공개 영양정보도 함께 참고합니다.\n\n"
                        + "이름·이메일·회원 ID·GPS 위치·Google 식당 정보·사진·리뷰는 보내지 않습니다. 영양정보 없는 메뉴는 메뉴명만 비교하며 영양값이나 분량을 만들어내지 않습니다. 식당 유형은 탐색 기준이며 실제 메뉴나 영양값을 보장하지 않습니다.\n\n"
                        + "동의하지 않아도 지도와 일반 검색을 이용할 수 있어요. 이 계정의 선택을 저장하며 전송 설정에서 언제든 해제할 수 있습니다.",
                "동의하고 안내 받기", "일반 검색만 이용", false, () -> {
                    guidanceConsentPending = false;
                    if (!started || !resumed || isFinishing() || isDestroyed() || !session.getAsBoolean() || api.memberId() != memberId) return;
                    if (!api.grantMealGuidanceConsent()) state.externalError = "안내 전송 동의를 저장하지 못했어요. 일반 검색을 이용할 수 있어요.";
                    continueSearch.run();
                }, decline).setOnCancelListener(dialog -> decline.run());
    }

    private void showMealGuidanceSettings() {
        if (!started || !resumed || isFinishing() || isDestroyed()) return;
        if (!api.hasMealGuidanceConsent()) {
            showMealGuidanceConsent(() -> {
                if (state.stage == Stage.RESULTS && Place.validCoordinates(state.latitude, state.longitude)) {
                    state.stage = Stage.READY; state.search(api, state.latitude, state.longitude);
                } else requestLocation();
            });
            return;
        }
        final long memberId = api.memberId(); final BooleanSupplier session = api.sessionValidity();
        ConfirmSheet.show(this, "식사 선택 안내 전송 설정",
                "주변 검색에서 목표·목표 영양 수치, 식사 이름·시간대·영양 요약, 운동 이름·시간·소모량, 체중 목표 방향과 공식 메뉴 이름·공개 영양정보를 OpenAI에 보냅니다. 계정 식별정보·위치·Google 식당 정보·사진·리뷰는 보내지 않습니다. 해제하면 진행 중인 요청과 화면의 개인화 결과를 닫고 일반 검색으로 돌아갑니다. 이미 전송된 요청은 되돌릴 수 없습니다.",
                "전송 동의 해제", "유지하기", false, () -> {
                    if (!started || !resumed || isFinishing() || isDestroyed() || !session.getAsBoolean() || api.memberId() != memberId) return;
                    api.revokeMealGuidanceConsent();
                    state.withdrawMealGuidance(); state.emit();
                    if (api.hasSession() && state.consented && Place.validCoordinates(state.latitude, state.longitude)) {
                        state.stage = Stage.READY; state.search(api, state.latitude, state.longitude);
                    }
                });
    }

    private void renderMealGuidance(LinearLayout page) {
        LinearLayout guidance = column(this);
        guidance.setTag("restaurant-meal-guidance");
        guidance.setPadding(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        guidance.setBackground(round(this, SOFT, 16, 0));
        MealGuidance meal = state.result.mealGuidance;
        boolean menuReady = "COMPARED".equals(state.result.menuPersonalization.status);
        LinearLayout heading = row(this);
        heading.addView(text(this, "이번 식사 선택", 14, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        if (meal.ready() || menuReady) {
            TextView details = text(this, "기준 보기", 12, BLUE, true);
            details.setTag("restaurant-meal-guidance-details"); details.setGravity(Gravity.CENTER);
            details.setMinimumHeight(dp(this, 44)); details.setMinWidth(dp(this, 64)); details.setFocusable(true);
            details.setOnClickListener(view -> {
                StringBuilder message = new StringBuilder(meal.summary);
                for (MealDirection direction : meal.directions) message.append("\n\n").append(direction.title).append("\n").append(direction.reason);
                for (String limitation : meal.limitations) message.append("\n\n• ").append(limitation);
                if (menuReady) for (MenuComparisonRanking selection : state.result.menuPersonalization.rankings) {
                    message.append("\n\n").append(selection.priorityLabel());
                    message.append("\n").append(selection.detailText());
                }
                message.append("\n\n공식 메뉴명과 공개된 영양정보만 참고합니다. 미공개 영양값·분량은 비교하지 않으며, 실제 판매 여부는 주문 전에 확인하세요. 식당 유형만 연결한 후보는 메뉴가 확인된 결과가 아니에요.");
                ConfirmSheet.info(this, "이번 식사 선택 기준", message.toString().trim(), "확인");
            });
            heading.addView(details, new LinearLayout.LayoutParams(-2, dp(this, 44)));
        }
        guidance.addView(heading);
        TextView summary = text(this, state.result.mealSummary(), 12, MUTED, false);
        summary.setTag("restaurant-meal-guidance-summary"); summary.setMaxLines(3);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END); add(guidance, summary, 4);
        if (menuReady) add(guidance, text(this, "공식 메뉴 " + state.result.menuPersonalization.rankings.size() + "개를 내 기록으로 비교", 12, BLUE, true), 5);
        if (meal.ready()) {
            LinearLayout labels = row(this);
            for (MealDirection direction : meal.directions) {
                TextView label = text(this, direction.title, 12, BLUE, true);
                label.setSingleLine(true); label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                label.setPadding(0, dp(this, 4), dp(this, 10), dp(this, 4));
                labels.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            }
            add(guidance, labels, 5);
        }
        add(page, guidance, 14);
    }

    private void revokeLocationConsent() {
        if (!locationConsent.revoke()) { state.externalError = "동의를 해제하지 못했어요. 다시 시도해 주세요."; render(); return; }
        state.consented = false; state.initialSearchPending = false;
        cancelLocation(false);
        state.cancelSearch();
        clearPhotos(); destroyMap();
        state.latitude = state.longitude = Double.NaN;
        state.result = PlacesResult.empty(); state.selected = null; state.error = state.externalError = "";
        state.stage = Stage.CONSENT; state.emit();
    }

    private void loadVisiblePhotos() {
        if (!started || !resumed || isFinishing() || isDestroyed() || state.stage != Stage.RESULTS) return;
        Rect visible = new Rect();
        for (RestaurantPhotoPanel panel : new ArrayList<>(photoPanels))
            if (panel.getGlobalVisibleRect(visible) && visible.height() > 0 && visible.width() > 0) panel.ensureLoaded();
    }

    @SuppressLint("MissingPermission") // Permission is checked immediately before each foreground request.
    private void locateOnce() {
        if (!state.consented || !started || !resumed || isFinishing() || state.stage == Stage.LOCATING || state.stage == Stage.SEARCHING) return;
        if (!hasLocationPermission()) { state.stage = Stage.DENIED; state.emit(); return; }
        cancelLocation(false);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        boolean finePermission = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        List<String> providers = Collections.emptyList();
        try {
            if (locationManager != null)
                providers = CurrentLocationAttempt.providers(locationManager.getProviders(true));
        } catch (RuntimeException unavailable) { /* Report a user-facing state without logging location details. */ }
        if (providers.isEmpty()) { state.stage = Stage.LOCATION_OFF; state.emit(); return; }
        state.approximate = !finePermission;
        state.stage = Stage.LOCATING; state.emit();
        final int generation = ++locationGeneration;
        locationAttempt = new CurrentLocationAttempt(providers);
        locationTimeout = () -> finishLocationTimeout(generation);
        handler.postDelayed(locationTimeout, LOCATION_TIMEOUT_MS);
        // An enabled fused/network provider can still return null. Keep GPS and other providers
        // available within this one foreground window rather than making the user retry providers.
        for (String provider : providers) {
            if (generation != locationGeneration || state.stage != Stage.LOCATING) break;
            requestProvider(generation, provider);
        }
    }

    @SuppressLint("MissingPermission") // Called only inside the checked foreground attempt.
    private void requestProvider(int generation, String provider) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                CancellationSignal cancellation = new CancellationSignal();
                locationCancellations.add(cancellation);
                locationManager.getCurrentLocation(provider, cancellation, ContextCompat.getMainExecutor(this), location -> finishLocation(generation, provider, location));
            } else {
                LocationListener listener = new LocationListener() {
                    @Override public void onLocationChanged(Location location) { finishLocation(generation, provider, location); }
                    @Override public void onProviderDisabled(String disabled) {
                        if (provider.equals(disabled)) finishLocation(generation, provider, null);
                    }
                    @Override public void onProviderEnabled(String enabled) { }
                    @Override public void onStatusChanged(String ignored, int status, Bundle extras) { }
                };
                locationListeners.add(listener);
                locationManager.requestSingleUpdate(provider, listener, Looper.getMainLooper());
            }
        } catch (SecurityException denied) {
            if (!hasLocationPermission()) { cancelLocation(false); state.stage = Stage.DENIED; state.emit(); }
            else finishLocation(generation, provider, null);
        } catch (RuntimeException unavailable) { finishLocation(generation, provider, null); }
    }

    private void finishLocation(int generation, String provider, Location location) {
        if (generation != locationGeneration || state.stage != Stage.LOCATING || !started || locationAttempt == null) return;
        CurrentLocationAttempt.Fix fix = location == null ? null : new CurrentLocationAttempt.Fix(
                location.getLatitude(), location.getLongitude(), location.getElapsedRealtimeNanos());
        CurrentLocationAttempt.Outcome outcome = locationAttempt.complete(provider, fix, SystemClock.elapsedRealtimeNanos());
        if (outcome == CurrentLocationAttempt.Outcome.WAITING || outcome == CurrentLocationAttempt.Outcome.IGNORED) return;
        cancelLocation(false); // Invalidates this generation before any request can be enqueued.
        if (outcome == CurrentLocationAttempt.Outcome.EXHAUSTED) {
            state.stage = Stage.TIMEOUT; state.emit(); return;
        }
        state.search(api, fix.latitude, fix.longitude);
    }

    private void finishLocationTimeout(int generation) {
        if (generation != locationGeneration || state.stage != Stage.LOCATING || !started) return;
        cancelLocation(false);
        state.stage = Stage.TIMEOUT; state.emit();
    }

    private void cancelLocation(boolean stopped) {
        locationGeneration++;
        if (locationAttempt != null) locationAttempt.cancel();
        locationAttempt = null;
        if (locationTimeout != null) handler.removeCallbacks(locationTimeout);
        locationTimeout = null;
        for (CancellationSignal cancellation : locationCancellations) cancellation.cancel();
        locationCancellations.clear();
        if (locationManager != null) {
            for (LocationListener listener : locationListeners) {
                try { locationManager.removeUpdates(listener); } catch (RuntimeException ignored) { }
            }
        }
        locationListeners.clear();
        if (stopped && state != null && state.stage == Stage.LOCATING) { state.stage = Stage.STOPPED; state.emit(); }
    }

    private void renderMenuComparison(LinearLayout page) {
        // Manual comparison remains available only where verified menu references exist.
        // Missing menus are ordinary discovery, not a disabled/error surface.
        if (state.comparisonRefs().isEmpty()) return;
        LinearLayout section = column(this);
        menuComparisonSection = section;
        section.setTag("restaurant-menu-comparison-section");
        section.setPadding(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        section.setBackground(round(this, WHITE, 16, LINE));
        fillMenuComparisonSection(section);
        add(page, section, 14);
    }

    /** AI-only updates must not recreate photo panels, cards, the radius control or Maps. */
    private void refreshMenuComparison() {
        if (screen == null || isFinishing() || isDestroyed()) return;
        if (menuComparisonSection == null || state.stage != Stage.RESULTS) return;
        int oldY = screen.scroll.getScrollY();
        menuComparisonSection.removeAllViews();
        fillMenuComparisonSection(menuComparisonSection);
        for (MenuAnnotationPanel annotation : new ArrayList<>(menuAnnotations))
            renderMenuAnnotations(annotation.view, annotation.menu);
        screen.scroll.post(() -> {
            if (!isFinishing() && !isDestroyed()) screen.scroll.scrollTo(0, oldY);
        });
    }

    private void fillMenuComparisonSection(LinearLayout section) {
        section.addView(text(this, "내 기록으로 메뉴 비교", 14, INK, true));
        List<String> refs = state.comparisonRefs();
        String message;
        if (refs.isEmpty()) message = state.unavailableComparisonMessage();
        else switch (state.aiStage) {
            case CONSENT: message = "전송 내용을 확인한 뒤 선택해 주세요. 동의하지 않아도 검색할 수 있어요."; break;
            case COMPARING: message = "목표와 식사 기록을 참고해 메뉴를 비교하고 있어요…"; break;
            case COMPARED: message = "메뉴 " + state.aiResult.comparedMenuCount + "개를 비교했어요. 선택된 메뉴의 순위와 이유를 카드에서 확인해 주세요."; break;
            case NO_USEFUL_SELECTION: message = "현재 기록만으로 특정 메뉴를 고르기 어려워요. 공개 메뉴를 둘러보세요."; break;
            case NO_ELIGIBLE_MENUS: message = "연결된 메뉴 자료를 지금 비교에 사용할 수 없어요. 메뉴 출처를 확인하거나 식당을 다시 검색해 주세요."; break;
            case REVIEW_REQUIRED: message = "저장한 목표와 식사 기록을 먼저 확인해 주세요. 식당 검색과 메뉴 정보는 그대로 이용할 수 있어요."; break;
            case UNAVAILABLE: message = "지금은 메뉴를 비교할 수 없어요. 식당 검색과 공식 메뉴 정보는 계속 이용할 수 있어요."; break;
            case ERROR: message = state.aiError; break;
            case STOPPED: message = "메뉴 비교를 중단했어요. 원할 때 다시 눌러 비교할 수 있어요."; break;
            default: message = "NO_USEFUL_SELECTION".equals(state.result.menuPersonalization.status)
                    ? "현재 기록만으로 특정 메뉴를 고르기 어려워요. 공개 메뉴를 둘러보세요."
                    : "COMPARED".equals(state.result.menuPersonalization.status)
                    ? "이번 검색의 추천 메뉴는 이미 목표와 식사·운동 기록을 참고해 골랐어요. 필요하면 메뉴만 다시 비교할 수 있어요."
                    : refs.size() + "개의 공식 메뉴를 목표와 식사 기록으로 비교해요. 식당 순서는 바뀌지 않아요.";
        }
        TextView status = text(this, message, 12, MUTED, false);
        status.setTag("restaurant-menu-comparison-status");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(section, status, 7);
        menuComparisonButton = button(this, state.aiStage == AiStage.COMPARING ? "비교 중…"
                : state.aiStage == AiStage.COMPARED ? "다시 비교" : "메뉴 비교", true, this::requestMenuComparison);
        menuComparisonButton.setTag("restaurant-menu-comparison");
        menuComparisonButton.setEnabled(!refs.isEmpty() && state.stage == Stage.RESULTS && !state.aiBusy()
                && state.aiStage != AiStage.NO_ELIGIBLE_MENUS && started && resumed);
        menuComparisonButton.setMinimumHeight(dp(this, 44));
        add(section, menuComparisonButton, 9);
        if (state.aiStage == AiStage.COMPARING) {
            TextView cancel = text(this, "비교 중단", 12, MUTED, false);
            cancel.setGravity(Gravity.CENTER); cancel.setMinimumHeight(dp(this, 44)); cancel.setFocusable(true);
            cancel.setTag("restaurant-menu-comparison-cancel");
            cancel.setOnClickListener(view -> { state.discardComparison(); state.aiStage = AiStage.STOPPED; state.emitAi(); });
            add(section, cancel, 0);
        }
    }

    private void requestMenuComparison() {
        if (!started || !resumed || isFinishing() || isDestroyed() || state.stage != Stage.RESULTS || state.aiBusy()) return;
        if (state.attachAccount(api.memberId())) { state.aiConsented = api.hasMenuComparisonConsent(); state.emit(); return; }
        List<String> refs = state.comparisonRefs();
        if (refs.isEmpty()) return;
        if (state.aiConsented && api.hasMenuComparisonConsent()) { state.compareMenus(api); return; }
        state.discardComparison();
        final int generation = state.aiGeneration;
        final long memberId = api.memberId();
        state.aiStage = AiStage.CONSENT; state.emitAi();
        ConfirmSheet.show(this, "기록 기반 메뉴 비교 전송 동의",
                "하루 목표 열량, 오늘과 최근 식사 기록의 영양 요약, 검수된 공식 메뉴 정보를 서버를 통해 OpenAI에 보냅니다.\n\n"
                        + "이름·이메일·체중·GPS 위치·Google 식당명·평점·사진은 보내지 않습니다.\n\n"
                        + "동의하지 않아도 식당 검색과 지도를 사용할 수 있습니다. 동의 후에도 직접 비교를 누를 때만 전송하며, 메뉴 비교 전송 설정에서 언제든 해제할 수 있어요.",
                "동의하고 비교", "검색만 이용", false, () -> {
                    if (!started || !resumed || isFinishing() || isDestroyed()
                            || !state.sameComparisonSelection(generation, memberId, refs) || api.memberId() != memberId) return;
                    if (!api.grantMenuComparisonConsent()) {
                        state.aiStage = AiStage.ERROR; state.aiError = "전송 동의를 저장하지 못했어요. 로그인과 설정을 확인한 뒤 다시 시도해 주세요.";
                        state.emitAi(); return;
                    }
                    state.aiConsented = true; state.aiStage = AiStage.IDLE; state.compareMenus(api);
                }).setOnDismissListener(dialog -> {
                    if (!state.cleared && state.aiGeneration == generation && state.aiStage == AiStage.CONSENT) {
                        state.aiStage = AiStage.IDLE; state.emitAi();
                    }
                });
    }

    private void showMenuComparisonSettings() {
        if (!started || !resumed || isFinishing() || isDestroyed()) return;
        if (!api.hasMenuComparisonConsent()) {
            ConfirmSheet.info(this, "메뉴 비교 전송 설정", "아직 전송에 동의하지 않았어요. 메뉴 비교를 처음 누를 때 전송 내용을 확인하고 선택할 수 있습니다. 식당 검색은 동의 없이도 이용할 수 있어요.", "확인");
            return;
        }
        final long memberId = api.memberId();
        ConfirmSheet.show(this, "메뉴 비교 전송 설정", "직접 메뉴 비교를 누를 때 필요한 식사 기록 요약과 공식 메뉴 정보만 OpenAI에 보냅니다. 동의를 해제하면 진행 중인 비교와 화면의 비교 결과를 지웁니다. 이미 전송된 요청을 되돌리거나 제공자 쪽 자료를 삭제하는 기능은 아닙니다.",
                "전송 동의 해제", "유지하기", false, () -> {
                    if (!started || !resumed || isFinishing() || isDestroyed()) return;
                    if (api.memberId() != memberId) { state.attachAccount(api.memberId()); state.aiConsented = api.hasMenuComparisonConsent(); state.emit(); return; }
                    state.discardComparison();
                    if (!api.revokeMenuComparisonConsent()) {
                        state.aiConsented = false; state.aiStage = AiStage.ERROR;
                        state.aiError = "동의를 저장소에서 해제하지 못했어요. 이 화면의 비교는 중단했으며, 전송 설정을 다시 확인해 주세요.";
                    } else state.aiConsented = false;
                    state.emitAi();
                });
    }

    private void renderRestaurantCards(LinearLayout page) {
        cardSection = column(this);
        cardSection.addView(text(this, "식당 살펴보기", 18, INK, true));
        LinearLayout navigation = row(this);
        TextView hint = text(this, "찾은 식당 " + state.result.places.size() + "곳" + (state.result.places.size() > 1 ? " · 좌우로 넘겨보세요" : ""), 12, MUTED, false);
        navigation.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        cardPosition = text(this, "", 12, BLUE, true);
        cardPosition.setTag("restaurant-card-position");
        cardPosition.setGravity(Gravity.CENTER);
        cardPosition.setPadding(dp(this, 10), dp(this, 6), dp(this, 10), dp(this, 6));
        cardPosition.setBackground(round(this, SOFT, 10, 0));
        cardPosition.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        navigation.addView(cardPosition, new LinearLayout.LayoutParams(-2, -2));
        previousRestaurant = button(this, "‹", false, () -> selectRestaurant(state.selectedIndex() - 1, true));
        nextRestaurant = button(this, "›", false, () -> selectRestaurant(state.selectedIndex() + 1, true));
        previousRestaurant.setContentDescription("이전 식당"); nextRestaurant.setContentDescription("다음 식당");
        for (ActionButton control : new ActionButton[]{previousRestaurant, nextRestaurant}) {
            control.setTextSize(26); control.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48));
            params.leftMargin = dp(this, 6); navigation.addView(control, params);
        }
        add(cardSection, navigation, 4);
        state.selectPlace(state.selectedIndex());
        cardDeck = new SwipeCardDeck(this);
        cardDeck.bind(state.result.places.size(), state.selectedIndex(), index -> createPlaceCard(state.result.places.get(index)),
                this::releaseCardPhotos, index -> {
                    if (!state.selectPlace(index)) return;
                    updateCardNavigation();
                    synchronizeMarkerSelection(true);
                    // Moving from a long card to a short one must not leave the next restaurant's
                    // title above the viewport. This changes position, never the result ordering.
                    final LinearLayout expected = cardSection;
                    screen.scroll.post(() -> {
                        if (expected == cardSection && screen.scroll.getScrollY() > expected.getTop())
                            screen.scroll.scrollTo(0, expected.getTop());
                        loadVisiblePhotos();
                    });
                });
        add(cardSection, cardDeck, 12);
        add(page, cardSection, 18);
        updateCardNavigation();
    }

    private void updateCardNavigation() {
        if (cardPosition == null) return;
        int index = state.selectedIndex(), count = state.result.places.size();
        cardPosition.setText(getString(R.string.restaurant_card_position, index + 1, count));
        cardPosition.setContentDescription(getString(R.string.restaurant_card_position_accessibility, index + 1, count));
        previousRestaurant.setEnabled(index > 0); nextRestaurant.setEnabled(index + 1 < count);
    }

    private void selectRestaurant(int index, boolean animate) {
        if (cardDeck == null || index < 0 || index >= state.result.places.size()) return;
        cardDeck.select(index, animate);
    }

    private void releaseCardPhotos(View removed) {
        for (RestaurantPhotoPanel panel : new ArrayList<>(photoPanels)) {
            View parent = panel;
            while (true) {
                if (parent == removed) { panel.dispose(); photoPanels.remove(panel); break; }
                if (!(parent.getParent() instanceof View)) break;
                parent = (View) parent.getParent();
            }
        }
        for (MenuAnnotationPanel annotation : new ArrayList<>(menuAnnotations)) {
            View parent = annotation.view;
            while (true) {
                if (parent == removed) { menuAnnotations.remove(annotation); break; }
                if (!(parent.getParent() instanceof View)) break;
                parent = (View) parent.getParent();
            }
        }
    }

    private void disposeCardDeck() {
        if (cardDeck != null) cardDeck.dispose();
        cardDeck = null;
    }

    private void renderMap(LinearLayout page) {
        if (!BuildConfig.MAPS_CONFIGURED) {
            add(page, text(this, "아래 카드를 넘겨 가까운 식당을 확인해 주세요.", 14, MUTED, false), 18);
        } else {
            ensureMap();
            mapContainer = new FrameLayout(this) {
                    @Override public boolean dispatchTouchEvent(MotionEvent event) {
                        getParent().requestDisallowInterceptTouchEvent(event.getActionMasked() != MotionEvent.ACTION_UP && event.getActionMasked() != MotionEvent.ACTION_CANCEL);
                        return super.dispatchTouchEvent(event);
                    }
                };
            if (mapView != null) mapContainer.addView(mapView, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(this, 240));
            params.topMargin = dp(this, 14); page.addView(mapContainer, params);
            mapStatus = text(this, "", 13, MUTED, false); add(page, mapStatus, 12);
            mapStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            mapRetry = button(this, "지도 다시 불러오기", false, this::retryEmbeddedMap); add(page, mapRetry, 6);
            refreshMapStatus(); updateMap();
        }
        // Third-party attribution remains available even when its restaurant marker is not selected.
        List<String> all = new ArrayList<>();
        for (Place place : state.result.places) for (Attribution item : place.attributions) {
            String label = item.label(); if (!label.isEmpty() && !all.contains(label)) all.add(label);
        }
        if (!all.isEmpty()) add(page, text(this, "장소 정보 제공\n" + String.join("\n", all), 12, MUTED, false), 16);
    }

    private void renderSelectedPlace() {
        if (cardDeck == null || state.result.places.isEmpty()) return;
        cardDeck.select(state.selectedIndex(), false);
        updateCardNavigation();
        synchronizeMarkerSelection(false);
        screen.scroll.post(this::loadVisiblePhotos);
    }

    private void retryEmbeddedMap() {
        destroyMap(); mapInitializationFailed = false; mapPositionFailed = false;
        ensureMap();
        if (mapContainer != null && mapView != null) mapContainer.addView(mapView, new FrameLayout.LayoutParams(-1, -1));
        updateMap(); synchronizeMapVisibility();
    }

    private View createPlaceCard(Place place) {
        LinearLayout card = column(this); card.setPadding(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 12));
        card.setTag("restaurant-swipe-card");
        card.setSaveEnabled(false); card.setSaveFromParentEnabled(false);
        card.setBackground(round(this, WHITE, 20, LINE));
        if (!place.photos.isEmpty()) {
            RestaurantPhotoPanel photos = new RestaurantPhotoPanel(this, api, place.name, place.photos, photoDecoder,
                    () -> started && resumed && state.stage == Stage.RESULTS && state.selected == place
                            && !isFinishing() && !isDestroyed(), this::confirmPhotoExternal);
            photos.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> loadVisiblePhotos());
            photoPanels.add(photos); card.addView(photos); add(card, text(this, place.name, 20, INK, true), 14);
        } else card.addView(text(this, place.name, 20, INK, true));
        LinearLayout badges = row(this);
        boolean matched = "VERIFIED_MENU_MATCH".equals(place.recommendationTier);
        boolean typeGuidance = "TYPE_GUIDANCE".equals(place.recommendationBasis);
        boolean recordMenuGuidance = "RECORD_MENU_GUIDANCE".equals(place.recommendationBasis);
        TextView tier = text(this, recordMenuGuidance ? "내 기록으로 고른 메뉴" : typeGuidance ? "식사 선택 참고 유형" : matched ? "목표·기록 참고 메뉴" : "VERIFIED_MENU_AVAILABLE".equals(place.recommendationTier)
                ? "확인된 메뉴 있음" : "주변 식당 후보", 11, matched || typeGuidance || recordMenuGuidance ? BLUE : MUTED, true);
        tier.setPadding(dp(this, 9), dp(this, 6), dp(this, 9), dp(this, 6));
        tier.setBackground(round(this, matched || typeGuidance || recordMenuGuidance ? SOFT : BG, 9, 0)); badges.addView(tier);
        add(card, badges, 10);
        if (recordMenuGuidance) renderReasons(card, place);
        renderRating(card, place);
        add(card, text(this, place.address.isEmpty() ? "주소 정보가 없어요" : place.address, 14, MUTED, false), 8);
        String distance = Double.isFinite(place.distanceMeters) ? place.distanceMeters >= 1000
                ? String.format(Locale.KOREA, "직선 거리 %.1fkm", place.distanceMeters / 1000)
                : String.format(Locale.KOREA, "직선 거리 %.0fm", place.distanceMeters) : "거리 정보가 없어요";
        add(card, text(this, distance, 13, BLUE, false), 10);
        if (!place.typeHints.isEmpty()) add(card, text(this, String.join(" · ", place.typeHints), 12, MUTED, false), 8);
        if (!recordMenuGuidance) renderReasons(card, place);
        if (typeGuidance && !place.orderingTips.isEmpty()) {
            TextView title = text(this, "주문할 때 참고", 12, BLUE, true);
            title.setTag("restaurant-ordering-tips-title"); add(card, title, 14);
            for (String tip : place.orderingTips) {
                TextView advice = text(this, "• " + tip, 12, INK, false);
                advice.setTag("restaurant-ordering-tip"); add(card, advice, 6);
            }
        }
        if ("AVAILABLE".equals(place.menuAvailability) && !place.menus.isEmpty()) {
            TextView menuHeading = text(this, place.hasBrandStandardMenus() ? "브랜드 공식 표준 메뉴"
                    : recordMenuGuidance ? "이번 식사에 살펴볼 메뉴" : "확인된 메뉴 참고", 14, INK, true);
            if (place.hasBrandStandardMenus()) menuHeading.setTag("menu-brand-standard");
            add(card, menuHeading, 16);
            if (place.hasBrandStandardMenus()) {
                TextView variation = text(this, "지점 별로 메뉴가 상이할 수 있습니다.", 12, MUTED, false);
                variation.setTag("menu-brand-variation-note"); add(card, variation, 6);
            }
            for (int i = 0; i < Math.min(3, place.menus.size()); i++) renderMenu(card, place.menus.get(i));
        }
        add(card, button(this, "Google Maps에서 보기", false, () -> openMaps(MapLinks.forPlace(place.googleMapsUri, place.name, place.address, place.placeId))), 10);
        for (Attribution item : place.attributions) if (!item.label().isEmpty()) add(card, text(this, item.label(), 12, MUTED, false), 8);
        return card;
    }

    private void renderRating(LinearLayout card, Place place) {
        String rating = Double.isFinite(place.rating) ? String.format(Locale.KOREA, "★ %.1f", place.rating) : "평점 정보 없음";
        String reviews = place.userRatingCount >= 0 ? "Google 리뷰 " + String.format(Locale.KOREA, "%,d", place.userRatingCount) + "개" : "리뷰 수 미확인";
        TextView facts = text(this, rating + " · " + reviews, 13, Double.isFinite(place.rating) ? INK : MUTED, true);
        add(card, facts, 10);
    }

    private void renderReasons(LinearLayout card, Place place) {
        LinearLayout reason = column(this); reason.setPadding(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        reason.setBackground(round(this, BG, 13, 0));
        reason.addView(text(this, "GENERAL_DISCOVERY".equals(place.recommendationBasis) ? "탐색 참고"
                : "RECORD_MENU_GUIDANCE".equals(place.recommendationBasis) ? "내 기록과 메뉴 비교" : "추천 이유", 11, BLUE, true));
        List<String> reasons = place.recommendationReasons;
        boolean recordMenuGuidance = "RECORD_MENU_GUIDANCE".equals(place.recommendationBasis);
        if (recordMenuGuidance) add(reason, text(this, "내 기록을 참고해 고른 메뉴가 있어요.", 12, INK, false), 6);
        else if (reasons.isEmpty()) add(reason, text(this, "DISCOVERY_ONLY".equals(place.recommendationTier)
                ? "주변 식당을 둘러보고 실제 메뉴를 확인해 보세요."
                : "출처에서 확인한 메뉴가 있어 주문할 때 참고할 수 있어요.", 12, INK, false), 6);
        else for (int i = 0; i < Math.min(1, reasons.size()); i++) {
            TextView preview = text(this, "• " + reasons.get(i), 12, INK, false);
            preview.setMaxLines(3); preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            add(reason, preview, 6);
        }
        if (!reasons.isEmpty() || !place.menuGuide.isEmpty()) add(reason, button(this, "추천 이유 더 보기", false, () -> {
            StringBuilder detail = new StringBuilder();
            LinkedHashSet<String> lines = new LinkedHashSet<>();
            if (recordMenuGuidance) for (Menu menu : place.menus) {
                MenuComparisonRanking selection = state.result.menuPersonalization.forRef(menu.comparisonRef);
                if (selection != null) lines.add(menu.name + "\n" + selection.detailText());
            }
            if (lines.isEmpty()) lines.addAll(reasons);
            for (String value : lines) detail.append(value).append("\n\n");
            if (recordMenuGuidance) for (String tip : new LinkedHashSet<>(place.orderingTips))
                detail.append("• ").append(tip).append("\n\n");
            if (!place.menuGuide.isEmpty()) detail.append(place.menuGuide).append("\n\n");
            if ("RECORD_MENU_GUIDANCE".equals(place.recommendationBasis)) detail.append("내 목표와 식사·운동 기록을 공식 메뉴와 함께 참고했어요. 메뉴명만 비교한 항목은 영양값·분량을 확인한 결과가 아니에요. 실제 판매 여부는 주문 전에 확인하세요.");
            else if ("TYPE_GUIDANCE".equals(place.recommendationBasis)) detail.append("식당 유형만 참고한 탐색 안내입니다. 실제 판매 메뉴나 영양값을 확인한 결과는 아니에요.");
            else if ("DISCOVERY_ONLY".equals(place.recommendationTier)) detail.append("일반 탐색 후보예요. 건강 목표에 맞는 식당이라고 판단한 결과는 아닙니다.");
            else detail.append("확인된 메뉴와 입력한 목표를 참고한 안내예요. 실제 판매 메뉴와 분량은 주문 전에 확인하세요.");
            ConfirmSheet.info(this, "추천 이유 · " + place.name, detail.toString().trim(), "확인");
        }), 4);
        add(card, reason, 12);
    }

    private void confirmPhotoExternal(String title, String url) {
        if (MenuSourceLinks.safeUrl(url) != null) confirmExternal(title, url, "사진 출처와 제공자 정보를 외부 앱에서 확인합니다.");
    }

    private void confirmExternal(String title, String candidate, String explanation) {
        String safe = MenuSourceLinks.safeUrl(candidate);
        if (safe == null) return;
        ConfirmSheet.show(this, title, explanation, "열기", "취소", false, () -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE)); }
            catch (ActivityNotFoundException | SecurityException unavailable) {
                ConfirmSheet.info(this, "외부 정보를 열 수 없어요", "웹 브라우저나 Google Maps 앱이 설치되어 있는지 확인해 주세요.", "확인");
            }
        });
    }

    private void renderPersonalization(LinearLayout page) {
        if (state.result.mealGuidance.ready() || "COMPARED".equals(state.result.menuPersonalization.status)) return;
        if (state.legacyFallback) {
            add(page, text(this, "서버 업데이트 후 기록 기반 추천을 이용할 수 있어요. 지금은 가까운 식당 목록만 표시합니다.", 13, BLUE, false), 16);
            return;
        }
        Personalization info = state.result.personalization;
        if (info == null) {
            add(page, text(this, "기록 기반 안내를 확인하지 못했어요. 식당·메뉴 정보를 직접 확인해 주세요.", 13, MUTED, false), 16);
            return;
        }
        LinearLayout summary = column(this); summary.setPadding(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 16));
        summary.setBackground(round(this, SOFT, 18, 0));
        summary.addView(text(this, "내 기록 기준", 11, BLUE, true));
        String status = "NO_GOAL".equals(info.status) ? "하루 목표가 없어 기록 중심으로 안내합니다."
                : "LIMITED_RECORDS".equals(info.status) ? "기록이 적어 안내에 한계가 있어요."
                : "GOAL_REVIEW_REQUIRED".equals(info.status) ? "건강 목표를 먼저 확인해 주세요."
                : "READY".equals(info.status) ? "입력한 목표와 기록을 참고했어요." : "기록 기반 안내를 확인해 주세요.";
        String goal = finitePositive(info.dailyCalorieGoal) ? "하루 목표 " + whole(info.dailyCalorieGoal) + " kcal" : "하루 목표 미설정";
        if (finitePositive(info.goalWeight)) goal += " · 목표 " + decimal(info.goalWeight) + " kg";
        add(summary, text(this, goal, 14, INK, true), 8);
        TodayRecords today = info.today;
        String food = Boolean.TRUE.equals(today.foodRecorded)
                ? "오늘 기록한 식사 " + known(today.calories, " kcal")
                : Boolean.FALSE.equals(today.foodRecorded) ? "오늘 식사 기록 없음" : "오늘 식사 기록 확인 안 됨";
        if (Boolean.TRUE.equals(today.foodRecorded) && finitePositive(today.foodRecordCount)) food += " · " + whole(today.foodRecordCount) + "건";
        add(summary, text(this, food, 13, INK, false), 6);
        String guide = info.guidance.isEmpty() ? status : info.guidance.get(0);
        TextView guideView = text(this, guide, 12, MUTED, false);
        guideView.setMaxLines(2); guideView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        add(summary, guideView, 6);
        String exercise = Boolean.TRUE.equals(today.exerciseRecorded)
                ? "오늘 기록한 운동 " + known(today.exerciseMinutes, "분")
                : Boolean.FALSE.equals(today.exerciseRecorded) ? "오늘 운동 기록 없음" : "오늘 운동 기록 확인 안 됨";
        RecentRecords recent = info.recent;
        String basis = "TODAY_RECORDS".equals(info.proteinComparisonBasis) ? "단백질 참고: 오늘 기록한 식사"
                : "RECENT_RECORDED_DAYS".equals(info.proteinComparisonBasis) ? "단백질 참고: 최근 기록한 날의 평균"
                : "비교에 사용할 식사 기록이 부족합니다.";
        final String foodSummary = food;
        add(summary, button(this, "추천 기준과 한계", false, () -> {
            StringBuilder details = new StringBuilder(status);
            if (!dateLabel(info.asOfDate).isEmpty()) details.append("\n\n기준일: ").append(dateLabel(info.asOfDate));
            if (finitePositive(info.latestWeight)) details.append("\n\n최근 체중 ").append(decimal(info.latestWeight)).append(" kg")
                    .append(dateLabel(info.latestWeightDate).isEmpty() ? "" : " · " + dateLabel(info.latestWeightDate));
            details.append("\n\n").append(foodSummary);
            if (Boolean.TRUE.equals(today.foodRecorded)) details.append("\n탄수화물 ").append(known(today.carbohydrate, " g"))
                    .append(" · 단백질 ").append(known(today.protein, " g")).append(" · 지방 ").append(known(today.fat, " g"));
            details.append("\n").append(exercise);
            if (finitePositive(recent.foodRecordedDays)) {
                details.append("\n\n").append(finitePositive(recent.days) ? "최근 " + whole(recent.days) + "일 · " : "최근 기간 · ")
                        .append("식사 기록 ").append(whole(recent.foodRecordedDays)).append("일")
                        .append("\n기록일 평균 ").append(known(recent.averageCalories, " kcal"))
                        .append("\n탄수화물 ").append(known(recent.averageCarbohydrate, " g")).append(" · 단백질 ")
                        .append(known(recent.averageProtein, " g")).append(" · 지방 ").append(known(recent.averageFat, " g"));
            }
            if (finitePositive(recent.exerciseRecordedDays)) details.append("\n최근 운동 기록 ")
                    .append(whole(recent.exerciseRecordedDays)).append("일 · ").append(known(recent.exerciseMinutes, "분"));
            details.append("\n\n").append(basis);
            for (String guidance : info.guidance) details.append("\n\n• ").append(guidance);
            for (String limitation : info.limitations) details.append("\n\n• ").append(limitation);
            RecommendationPolicy policy = state.result.policy;
            if (policy != null) {
                details.append("\n\n식당 추천 기준");
                for (String criterion : policy.criteria) details.append("\n• ").append(criterion);
                if (policy.verifiedMenuRestaurantCount >= 0) details.append("\n확인된 메뉴가 있는 식당 ").append(policy.verifiedMenuRestaurantCount).append("곳");
                if (policy.comparedMenuRestaurantCount >= 0) details.append("\n메뉴를 비교한 식당 ").append(policy.comparedMenuRestaurantCount).append("곳");
            }
            for (Place place : state.result.places) if (!place.menuGuide.isEmpty())
                details.append("\n\n").append(place.name).append("\n").append(place.menuGuide);
            details.append("\n\n기록하지 않은 식사는 0 kcal로 계산하지 않습니다. 업종이나 식당 이름만으로 메뉴 영양소를 추정하지 않습니다. 출처 정보와 실제 판매 메뉴가 다를 수 있으니 주문 전에 확인하세요.");
            ConfirmSheet.info(this, "추천 기준과 한계", details.toString(), "확인");
        }), 8);
        add(page, summary, 16);
    }

    private void renderMenuAnnotations(LinearLayout annotation, Menu menu) {
        annotation.removeAllViews();
        boolean automatic = state.aiStage != AiStage.COMPARED;
        MenuComparisonRanking comparison = automatic ? state.result.menuPersonalization.forRef(menu.comparisonRef)
                : state.aiResult.forRef(menu.comparisonRef);
        if (comparison != null) {
            final MenuComparisonRanking selected = comparison;
            final Personalization comparisonContext = automatic ? state.result.personalization : null;
            String tagPrefix = automatic ? "menu-personalization-" : "menu-comparison-";
            TextView priority = text(this, automatic ? comparison.personalizationLabel() : comparison.priorityLabel(), 11, BLUE, true);
            priority.setTag(tagPrefix + "priority");
            priority.setPadding(dp(this, 8), dp(this, 5), dp(this, 8), dp(this, 5));
            priority.setBackground(round(this, SOFT, 8, 0));
            add(annotation, priority, 7);
            if (comparison.explanation != null && !earlierMenuHasSameSummary(menu, comparison, automatic)) {
                LinearLayout why = column(this);
                why.setTag(tagPrefix + "explanation");
                why.addView(text(this, "이 메뉴를 고른 이유", 11, BLUE, true));
                TextView summary = text(this, comparison.explanation.summary, 13, INK, false);
                summary.setTag(tagPrefix + "reason");
                add(why, summary, 5);
                add(annotation, why, 9);
            } else if (comparison.explanation == null) {
                for (int index = 0; index < Math.min(1, comparison.reasons.size()); index++) {
                    TextView reason = text(this, comparison.reasons.get(index), 12, INK, false);
                    reason.setTag(tagPrefix + "reason"); reason.setMaxLines(3);
                    reason.setEllipsize(android.text.TextUtils.TruncateAt.END); add(annotation, reason, 6);
                }
            }
            // Keep the inline conclusion brief; the full calculation and every caveat stay accessible here.
            if (comparison.explanation != null || !comparison.reasons.isEmpty() || !comparison.limitations.isEmpty()) {
                TextView details = text(this, "상세 보기", 12, BLUE, false);
                details.setTag(tagPrefix + "details"); details.setMinimumHeight(dp(this, 44)); details.setGravity(Gravity.CENTER_VERTICAL);
                details.setContentDescription(menu.name + " 추천 상세 보기");
                details.setFocusable(true); details.setOnClickListener(view -> {
                    MenuNutritionDetailsSheet.show(this, MenuDetailContent.create(automatic, comparisonContext, menu, selected));
                });
                add(annotation, details, 2);
            }
        }
    }

    private boolean earlierMenuHasSameSummary(Menu menu, MenuComparisonRanking comparison, boolean automatic) {
        if (state.selected == null || comparison.explanation == null) return false;
        MenuComparisonResult result = automatic ? state.result.menuPersonalization : state.aiResult;
        for (int index = 0; index < Math.min(3, state.selected.menus.size()); index++) {
            Menu earlier = state.selected.menus.get(index);
            if (earlier == menu || earlier.comparisonRef.equals(menu.comparisonRef)) return false;
            MenuComparisonRanking previous = result.forRef(earlier.comparisonRef);
            if (previous != null && previous.explanation != null
                    && previous.explanation.summary.equals(comparison.explanation.summary)) return true;
        }
        return false;
    }

    private void renderMenu(LinearLayout parent, Menu menu) {
        LinearLayout item = column(this); item.setPadding(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        item.setBackground(round(this, BG, 14, 0));
        item.addView(text(this, menu.name, 15, INK, true));
        if (menu.publicFactsOnly()) {
            TextView facts = text(this, "공개 메뉴 정보", 11, MUTED, false);
            facts.setTag("menu-public-facts");
            add(item, facts, 5);
        }
        LinearLayout annotation = column(this);
        annotation.setTag("menu-comparison-annotations");
        item.addView(annotation);
        menuAnnotations.add(new MenuAnnotationPanel(annotation, menu));
        renderMenuAnnotations(annotation, menu);
        if (menu.developmentPreview) {
            TextView review = text(this, menu.previewLabel(), 11, MUTED, false);
            review.setTag("menu-development-preview");
            review.setPadding(dp(this, 8), dp(this, 4), dp(this, 8), dp(this, 4));
            review.setBackground(round(this, WHITE, 6, LINE));
            LinearLayout.LayoutParams badge = new LinearLayout.LayoutParams(-2, -2);
            badge.topMargin = dp(this, 7); item.addView(review, badge);
        }
        add(item, text(this, "UNKNOWN".equals(menu.portionStatus) ? "분량 미공개" : menu.portion, 12, MUTED, false), 5);
        if (menu.hasPublishedNutrition()) {
            add(item, text(this, menu.nutritionLabel(), 11, menu.developmentPreview ? MUTED : BLUE, !menu.developmentPreview), 8);
            add(item, text(this, "열량 " + known(menu.calories, " kcal"), 15, INK, true), 8);
            add(item, text(this, "탄수화물 " + known(menu.carbohydrate, " g") + " · 단백질 " + known(menu.protein, " g")
                    + " · 지방 " + known(menu.fat, " g"), 12, MUTED, false), 6);
        } else {
            TextView missingNutrition = text(this, menu.developmentPreview ? "개발용 · 영양 정보 미확인" : "영양 정보 미공개 · 메뉴명 참고", 12, MUTED, false);
            missingNutrition.setTag("menu-nutrition-unpublished"); add(item, missingNutrition, 8);
        }
        for (String reason : menu.reasons) add(item, text(this, reason, 12, INK, false), 8);
        String checked = dateLabel(menu.checkedAt);
        if (!checked.isEmpty()) add(item, text(this, "정보 확인 " + checked, 11, MUTED, false), 8);
        if (!menu.sourceUrl.isEmpty()) add(item, button(this, "메뉴 출처 보기", false, () -> confirmMenuSource(menu.sourceUrl)), 8);
        else add(item, text(this, "확인 가능한 출처 링크가 없어요. 주문 전 매장에 확인하세요.", 12, MUTED, false), 8);
        if (!menu.nutritionSourceUrl.isEmpty() && !menu.nutritionSourceUrl.equals(menu.sourceUrl))
            add(item, button(this, "영양 정보 출처 보기", false, () -> confirmMenuSource(menu.nutritionSourceUrl)), 8);
        add(parent, item, 10);
    }

    private void confirmMenuSource(String candidate) {
        String safe = MenuSourceLinks.safeUrl(candidate);
        if (safe == null) return;
        ConfirmSheet.show(this, "외부 메뉴 정보 열기", MenuSourceLinks.host(safe)
                + "의 웹페이지를 브라우저에서 엽니다. 정보와 실제 판매 메뉴가 다를 수 있어요.", "웹페이지 열기", "취소", false, () -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE)); }
            catch (ActivityNotFoundException | SecurityException unavailable) {
                state.externalError = "메뉴 출처를 열 수 없어요. 웹 브라우저가 설치되어 있는지 확인해 주세요."; render();
            }
        });
    }

    private static boolean finitePositive(double value) { return Double.isFinite(value) && value > 0; }
    private static String whole(double value) { return String.format(Locale.KOREA, "%,.0f", value); }
    private static String decimal(double value) { return value == Math.rint(value) ? whole(value) : String.format(Locale.KOREA, "%,.1f", value); }
    static String known(double value, String unit) { return Double.isFinite(value) && value >= 0 ? decimal(value) + unit : "미확인"; }
    private static String dateLabel(String value) {
        if (value == null || value.length() < 10) return "";
        try { return LocalDate.parse(value.substring(0, 10)).toString(); } catch (RuntimeException invalid) { return ""; }
    }

    private void ensureMap() {
        if (mapView != null || mapInitializationFailed) return;
        try {
            mapView = new MapView(this);
            mapView.setSaveEnabled(false); mapView.setSaveFromParentEnabled(false);
            mapView.onCreate(null); // Deliberately never consume or produce saved camera/location state.
            if (started) mapView.onStart(); if (resumed) mapView.onResume();
            final MapView created = mapView;
            created.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (mapView == created) { updateMap(); synchronizeMapVisibility(); }
            });
            mapView.getMapAsync(ready -> {
                if (mapView != created || isFinishing() || isDestroyed()) return;
                map = ready;
                map.getUiSettings().setMapToolbarEnabled(false);
                map.getUiSettings().setMyLocationButtonEnabled(false);
                map.getUiSettings().setZoomControlsEnabled(false);
                map.setOnMarkerClickListener(marker -> {
                    if (marker.getTag() instanceof Place) {
                        state.selectPlace(state.result.places.indexOf((Place) marker.getTag()));
                        renderSelectedPlace(); marker.showInfoWindow();
                    }
                    return true;
                });
                map.setOnInfoWindowClickListener(marker -> {
                    if (marker.getTag() instanceof Place) { Place place = (Place) marker.getTag(); openMaps(MapLinks.forPlace(place.googleMapsUri, place.name, place.address, place.placeId)); }
                });
                updateMap(); synchronizeMapVisibility();
            });
        } catch (RuntimeException unavailable) { destroyMap(); mapInitializationFailed = true; }
    }

    private void updateMap() {
        if (map == null || mapView == null || state.stage != Stage.RESULTS
                || !mapView.isAttachedToWindow() || !mapDisplay.canApplyCamera(state.revision, mapView.getWidth(), mapView.getHeight())) return;
        final int revision = state.revision;
        final GoogleMap target = map; final MapView targetView = mapView;
        try {
            restaurantMarkers.clear();
            target.clear();
            LatLngBounds.Builder bounds = new LatLngBounds.Builder(); int count = 0;
            for (Place place : state.result.places) if (Place.validCoordinates(place.latitude, place.longitude)) {
                LatLng point = new LatLng(place.latitude, place.longitude);
                Marker marker = target.addMarker(new MarkerOptions().position(point).title(place.name).snippet(place.address));
                if (marker != null) { marker.setTag(place); restaurantMarkers.add(marker); }
                bounds.include(point); count++;
            }
            mapDisplay.cameraUpdateStarted(SystemClock.uptimeMillis());
            target.setOnMapLoadedCallback(() -> {
                if (map != target || mapView != targetView || state.revision != revision) return;
                mapDisplay.loaded(); mapPositionFailed = false;
                synchronizeMapVisibility(); // Keep the existing map surface attached.
            });
            if (count > 1) target.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(),
                    targetView.getWidth(), targetView.getHeight(), dp(this, 48)));
            else if (count == 1) target.moveCamera(CameraUpdateFactory.newLatLngZoom(bounds.build().getCenter(), 15f));
            else if (Place.validCoordinates(state.latitude, state.longitude))
                target.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(state.latitude, state.longitude), 14f));
            else return;
            // A zero-size layout or a throwing camera operation must remain retryable.
            mapDisplay.cameraApplied(revision, targetView.getWidth(), targetView.getHeight());
            mapPositionFailed = false;
            synchronizeMarkerSelection(false);
        } catch (RuntimeException unavailable) {
            mapPositionFailed = true; // Do not log SDK exceptions that might contain location/key data.
        }
        synchronizeMapVisibility();
    }

    private void synchronizeMarkerSelection(boolean moveCamera) {
        if (map == null || state.stage != Stage.RESULTS || state.result.places.isEmpty()) return;
        Place selected = state.result.places.get(state.selectedIndex());
        try {
            for (Marker marker : restaurantMarkers) {
                boolean active = marker.getTag() == selected;
                marker.setIcon(BitmapDescriptorFactory.defaultMarker(active
                        ? BitmapDescriptorFactory.HUE_BLUE : BitmapDescriptorFactory.HUE_RED));
                marker.setZIndex(active ? 1f : 0f);
                if (active) marker.showInfoWindow(); else marker.hideInfoWindow();
            }
            if (moveCamera && mapView != null && mapView.isShown()
                    && Place.validCoordinates(selected.latitude, selected.longitude))
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(selected.latitude, selected.longitude),
                        Math.max(15f, map.getCameraPosition().zoom)));
        } catch (RuntimeException unavailable) {
            // A marker/camera failure must never undo the selected restaurant or show private SDK errors.
        }
    }

    private void pauseMapTimeout() {
        if (mapTimeout != null) handler.removeCallbacks(mapTimeout);
        mapTimeout = null; mapDisplay.setVisible(false, SystemClock.uptimeMillis());
    }

    private void synchronizeMapVisibility() {
        boolean visible = started && resumed && !isFinishing() && !isDestroyed()
                && state != null && state.stage == Stage.RESULTS
                && mapView != null && mapView.isAttachedToWindow() && mapView.isShown();
        long now = SystemClock.uptimeMillis();
        mapDisplay.setVisible(visible, now);
        if (mapTimeout != null) handler.removeCallbacks(mapTimeout);
        mapTimeout = null;
        long delay = mapDisplay.delayUntilTimeout(now);
        if (delay >= 0) {
            final MapView expected = mapView;
            mapTimeout = () -> {
                if (mapView != expected) return;
                mapDisplay.timeout(SystemClock.uptimeMillis());
                refreshMapStatus();
            };
            handler.postDelayed(mapTimeout, delay);
        }
        refreshMapStatus();
    }

    private MapDisplayState.Connection mapConnection() {
        try {
            ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (manager == null) return MapDisplayState.Connection.UNKNOWN;
            Network active = manager.getActiveNetwork();
            NetworkCapabilities capabilities = active == null ? null : manager.getNetworkCapabilities(active);
            return MapDisplayState.connection(active != null,
                    capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                    capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
        } catch (RuntimeException unavailable) { return MapDisplayState.Connection.UNKNOWN; }
    }

    private void refreshMapStatus() {
        if (mapStatus == null || mapRetry == null) return;
        MapDisplayState.Connection connection = mapConnection();
        String message = "";
        if (connection == MapDisplayState.Connection.OFFLINE)
            message = "인터넷에 연결되어 있지 않아요. Wi-Fi나 모바일 데이터를 켠 뒤 지도를 다시 불러와 주세요.";
        else if (connection == MapDisplayState.Connection.UNVALIDATED)
            message = "인터넷 연결이 아직 확인되지 않았어요. 네트워크 연결이나 Wi-Fi 로그인 화면을 확인해 주세요.";
        else if (mapInitializationFailed)
            message = "앱 안 지도를 시작하지 못했어요. 카드를 이용하거나 지도를 다시 불러와 주세요.";
        else if (mapPositionFailed)
            message = "지도 위치를 표시하지 못했어요. 카드를 이용하거나 지도를 다시 불러와 주세요.";
        else if (mapDisplay.hasTimedOut())
            message = "지도를 불러오는 데 시간이 걸려요. 인터넷 연결을 확인하거나 카드를 이용해 주세요.";
        else if (!mapDisplay.isLoaded()) message = "지도를 불러오고 있어요…";
        if (!message.contentEquals(mapStatus.getText())) mapStatus.setText(message);
        mapStatus.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        boolean retry = mapInitializationFailed || mapPositionFailed || mapDisplay.hasTimedOut()
                || connection == MapDisplayState.Connection.OFFLINE || connection == MapDisplayState.Connection.UNVALIDATED;
        mapRetry.setVisibility(retry ? View.VISIBLE : View.GONE);
    }

    private void openMaps(String link) {
        if (!MapLinks.isGoogleMapsHttps(link)) { state.externalError = "안전한 지도 링크를 확인하지 못했어요."; render(); return; }
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        try { startActivity(new Intent(intent).setPackage("com.google.android.apps.maps")); }
        catch (ActivityNotFoundException | SecurityException missingMaps) {
            try { startActivity(intent); }
            catch (ActivityNotFoundException | SecurityException missingBrowser) { state.externalError = "Google Maps나 웹 브라우저를 열 수 없어요. 앱 설치 여부를 확인해 주세요."; render(); }
        }
    }

    private void openSettings(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException missing) { state.externalError = "설정 화면을 열 수 없어요. 기기 설정에서 위치 권한을 확인해 주세요."; render(); }
    }

    @Override protected void onStart() { super.onStart(); started = true; if (mapView != null) mapView.onStart(); }
    @Override protected void onResume() {
        super.onResume(); resumed = true;
        state.aiForeground = true;
        boolean accountChanged = state.attachAccount(api.memberId());
        if (state.stage == Stage.SEARCHING && state.searchSessionValid != null && !state.searchSessionValid.getAsBoolean()) {
            state.cancelSearch(); state.guidanceSessionValid = null;
            state.stage = api.hasSession() ? Stage.READY : Stage.UNAUTHORIZED; state.emit();
        }
        if (state.guidanceSessionValid != null && !state.guidanceSessionValid.getAsBoolean()) {
            state.withdrawMealGuidance(); state.emit();
            if (state.consented && Place.validCoordinates(state.latitude, state.longitude)) {
                state.stage = Stage.READY; state.search(api, state.latitude, state.longitude);
            }
        }
        boolean consentNow = api.hasMenuComparisonConsent();
        boolean consentWithdrawn = state.aiConsented && !consentNow;
        state.aiConsented = consentNow;
        if (consentWithdrawn) state.discardComparison();
        if (accountChanged) state.emit();
        else if (consentWithdrawn) state.emitAi();
        if (radiusSlider != null) radiusSlider.setEnabled(!state.busy() && state.stage != Stage.UNAUTHORIZED);
        if (refreshRestaurants != null) refreshRestaurants.setEnabled(state.consented && !state.busy() && state.stage != Stage.UNAUTHORIZED);
        if (cardDeck != null) cardDeck.setEnabled(true); if (mapView != null) mapView.onResume();
        if (menuComparisonButton != null) menuComparisonButton.setEnabled(!state.comparisonRefs().isEmpty()
                && state.stage == Stage.RESULTS && !state.aiBusy() && state.aiStage != AiStage.NO_ELIGIBLE_MENUS);
        updateMap(); synchronizeMapVisibility();
        screen.root.post(() -> {
            if (!started || !resumed || isFinishing() || isDestroyed()) return;
            startPendingSearch();
            loadVisiblePhotos();
        });
    }
    private void startPendingSearch() {
        if (!started || !resumed || isFinishing() || isDestroyed()) return;
        if (state.initialSearchPending && state.consented && state.stage == Stage.READY) {
            state.initialSearchPending = false; requestLocation();
        }
    }
    @Override protected void onPause() { resumed = false; state.aiForeground = false; state.stopPendingComparison(); if (menuComparisonButton != null) menuComparisonButton.setEnabled(false); if (radiusSlider != null) radiusSlider.setEnabled(false); if (refreshRestaurants != null) refreshRestaurants.setEnabled(false); clearPhotos(); pauseMapTimeout(); if (mapView != null) mapView.onPause(); super.onPause(); }
    @Override protected void onStop() {
        started = false;
        state.aiForeground = false; state.stopPendingComparison();
        if (radiusSlider != null) radiusSlider.setEnabled(false);
        if (cardDeck != null) { cardDeck.select(state.selectedIndex(), false); cardDeck.setEnabled(false); }
        clearPhotos(); pauseMapTimeout(); cancelLocation(true); if (mapView != null) mapView.onStop(); super.onStop();
    }
    @Override public void onLowMemory() { super.onLowMemory(); clearPhotos(); if (mapView != null) mapView.onLowMemory(); }
    @Override protected void onDestroy() { cancelLocation(false); disposeCardDeck(); disposePhotos(); photoDecoder.shutdownNow(); destroyMap(); super.onDestroy(); }
    private void clearPhotos() { for (RestaurantPhotoPanel panel : photoPanels) panel.clear(); }
    private void disposePhotos() { for (RestaurantPhotoPanel panel : photoPanels) panel.dispose(); photoPanels.clear(); }
    // Intentionally no MapView.onSaveInstanceState or SavedStateHandle: no coordinates/camera/Places persistence.
    private void destroyMap() {
        pauseMapTimeout();
        if (mapView != null) {
            if (mapView.getParent() instanceof ViewGroup) ((ViewGroup) mapView.getParent()).removeView(mapView);
            if (resumed) mapView.onPause(); if (started) mapView.onStop(); mapView.onDestroy();
        }
        restaurantMarkers.clear();
        mapView = null; map = null; mapDisplay.reset(); mapPositionFailed = false;
    }

    enum Stage { CONSENT, READY, PERMISSION, LOCATING, SEARCHING, DENIED, LOCATION_OFF, TIMEOUT, STOPPED, RESULTS, ERROR, UNAUTHORIZED }
    enum AiStage { IDLE, CONSENT, COMPARING, COMPARED, UNAVAILABLE, NO_ELIGIBLE_MENUS, NO_USEFUL_SELECTION, REVIEW_REQUIRED, ERROR, STOPPED }

    private static final class MenuAnnotationPanel {
        final LinearLayout view;
        final Menu menu;
        MenuAnnotationPanel(LinearLayout view, Menu menu) { this.view = view; this.menu = menu; }
    }

    public static final class NearbyState extends ViewModel {
        final MutableLiveData<Integer> changed = new MutableLiveData<>(0);
        final MutableLiveData<Integer> aiChanged = new MutableLiveData<>(0);
        Stage stage = Stage.CONSENT;
        boolean consented, approximate, cleared, legacyFallback;
        boolean consentInitialized, initialSearchPending;
        int revision, searchGeneration;
        int radiusMeters = NearbySearchRadius.DEFAULT_METERS;
        int requestRadiusMeters = NearbySearchRadius.DEFAULT_METERS;
        double latitude = Double.NaN, longitude = Double.NaN;
        String error = "", externalError = "";
        PlacesResult result = PlacesResult.empty();
        Place selected;
        Call<?> request;
        BooleanSupplier searchSessionValid, guidanceSessionValid;
        AiStage aiStage = AiStage.IDLE;
        boolean aiConsented, aiForeground;
        int aiGeneration;
        long ownerMemberId = -1;
        Call<?> aiRequest;
        BooleanSupplier aiSessionValid;
        String aiError = "";
        MenuComparisonResult aiResult = MenuComparisonResult.empty();
        boolean attachAccount(long memberId) {
            if (ownerMemberId == memberId) return false;
            boolean changedAccount = ownerMemberId != -1;
            ownerMemberId = memberId;
            if (!changedAccount) return false;
            cancelSearch(); aiConsented = false;
            latitude = longitude = Double.NaN; result = PlacesResult.empty(); selected = null;
            error = externalError = ""; initialSearchPending = false; legacyFallback = false;
            stage = consented ? Stage.READY : Stage.CONSENT;
            return true;
        }
        boolean aiBusy() { return aiStage == AiStage.CONSENT || aiStage == AiStage.COMPARING; }
        List<String> comparisonRefs() {
            Set<String> refs = new LinkedHashSet<>();
            for (Place place : result.places) for (Menu menu : place.menus) {
                if (menu.eligibleComparisonRef()) refs.add(menu.comparisonRef);
                if (refs.size() == 60) return Collections.unmodifiableList(new ArrayList<>(refs));
            }
            return Collections.unmodifiableList(new ArrayList<>(refs));
        }
        String unavailableComparisonMessage() {
            int menus = 0;
            boolean hasNonPreview = false;
            for (Place place : result.places) for (Menu menu : place.menus) {
                menus++;
                if (!menu.developmentPreview) hasNonPreview = true;
            }
            if (menus == 0) return "이번 검색 결과에 연결된 메뉴 자료가 없어요. Google Maps의 메뉴 정보와는 별도로 확인된 메뉴 자료를 연결합니다. 식당 검색은 계속 이용할 수 있어요.";
            if (!hasNonPreview) return "표시된 메뉴는 사용 검토 중인 개발용 자료라 비교하지 않아요. 식당 검색과 메뉴 확인은 계속 이용할 수 있어요.";
            return "메뉴 자료는 연결되어 있지만 지금 사용할 수 있는 비교 정보가 없어요. 메뉴 출처를 확인하거나 식당을 다시 검색해 주세요. 식당 검색은 계속 이용할 수 있어요.";
        }
        boolean sameComparisonSelection(int generation, long memberId, List<String> refs) {
            return !cleared && aiForeground && consented && stage == Stage.RESULTS && aiGeneration == generation
                    && ownerMemberId == memberId && !refs.isEmpty() && comparisonRefs().equals(refs);
        }
        boolean currentComparison(int generation, long memberId, List<String> refs) {
            if (!sameComparisonSelection(generation, memberId, refs) || !aiConsented || aiStage != AiStage.COMPARING || aiSessionValid == null) return false;
            try { return aiSessionValid.getAsBoolean(); } catch (RuntimeException invalidScope) { return false; }
        }
        void discardComparison() {
            aiGeneration++;
            if (aiRequest != null) aiRequest.cancel(); aiRequest = null;
            aiSessionValid = null; aiStage = AiStage.IDLE; aiError = ""; aiResult = MenuComparisonResult.empty();
        }
        void stopPendingComparison() {
            if (!aiBusy()) return;
            discardComparison(); aiStage = AiStage.STOPPED; emitAi();
        }
        void compareMenus(HealthGateway api) {
            if (cleared || !aiForeground || !consented || stage != Stage.RESULTS || aiBusy()) return;
            if (attachAccount(api.memberId())) { emit(); return; }
            List<String> refs = comparisonRefs();
            discardComparison();
            if (refs.isEmpty()) { aiStage = AiStage.NO_ELIGIBLE_MENUS; emitAi(); return; }
            if (!aiConsented || !api.hasMenuComparisonConsent() || !api.hasSession()) {
                aiStage = AiStage.ERROR; aiError = "로그인과 메뉴 비교 전송 동의를 확인해 주세요."; emitAi(); return;
            }
            final int generation = aiGeneration;
            final long memberId = ownerMemberId;
            final BooleanSupplier session = api.sessionValidity();
            aiSessionValid = () -> session.getAsBoolean() && api.memberId() == memberId && api.hasMenuComparisonConsent();
            aiStage = AiStage.COMPARING; emitAi();
            Call<?> dispatched = api.compareMenus(refs, new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject response) {
                    if (!currentComparison(generation, memberId, refs)) { discardObsoleteComparison(api, generation); return; }
                    aiRequest = null; aiResult = MenuComparisonResult.parse(response, refs);
                    switch (aiResult.status) {
                        case "COMPARED": aiStage = AiStage.COMPARED; break;
                        case "NO_USEFUL_SELECTION": aiStage = AiStage.NO_USEFUL_SELECTION; break;
                        case "NO_ELIGIBLE_MENUS": aiStage = AiStage.NO_ELIGIBLE_MENUS; break;
                        case "REVIEW_REQUIRED": aiStage = AiStage.REVIEW_REQUIRED; break;
                        default: aiStage = AiStage.UNAVAILABLE;
                    }
                    emitAi();
                }
                @Override public void onError(ApiError failure) {
                    if (!currentComparison(generation, memberId, refs)) { discardObsoleteComparison(api, generation); return; }
                    aiRequest = null; aiStage = AiStage.ERROR;
                    aiError = failure.status == 400 ? "메뉴 정보가 바뀌었어요. 식당을 다시 검색한 뒤 비교해 주세요."
                            : failure.isUnauthorized() ? "로그인이 만료되었어요. 다시 로그인한 뒤 메뉴를 비교해 주세요."
                            : "지금은 메뉴를 비교할 수 없어요. 검색과 메뉴 정보는 계속 이용할 수 있어요.";
                    emitAi();
                }
            });
            // A gateway may reject synchronously; never retain a completed or obsolete handle afterward.
            if (currentComparison(generation, memberId, refs)) aiRequest = dispatched;
            else if (dispatched != null) dispatched.cancel();
        }
        private void discardObsoleteComparison(HealthGateway api, int generation) {
            if (cleared || aiGeneration != generation) return;
            if (attachAccount(api.memberId())) { aiConsented = api.hasMenuComparisonConsent(); emit(); return; }
            discardComparison(); aiStage = AiStage.STOPPED; emitAi();
        }
        int selectedIndex() {
            if (result.places.isEmpty()) return -1;
            return Math.max(0, result.places.indexOf(selected));
        }
        boolean selectPlace(int index) {
            if (cleared || index < 0 || index >= result.places.size()) return false;
            selected = result.places.get(index); return true;
        }
        boolean busy() { return stage == Stage.PERMISSION || stage == Stage.LOCATING || stage == Stage.SEARCHING; }
        boolean changeRadius(int meters) {
            NearbySearchRadius.indexOf(meters);
            if (cleared || busy() || stage == Stage.UNAUTHORIZED || radiusMeters == meters) return false;
            discardComparison(); radiusMeters = meters; return true;
        }
        void emit() { changed.setValue(changed.getValue() == null ? 0 : changed.getValue() + 1); }
        void emitAi() { aiChanged.setValue(aiChanged.getValue() == null ? 0 : aiChanged.getValue() + 1); }
        void search(HealthGateway api, double latitude, double longitude) {
            if (cleared || stage == Stage.SEARCHING) return;
            discardComparison();
            this.latitude = latitude; this.longitude = longitude;
            final int searchRadius = radiusMeters;
            requestRadiusMeters = searchRadius;
            final int generation = ++searchGeneration;
            searchSessionValid = api.sessionValidity();
            boolean guided = BuildConfig.MEAL_GUIDANCE_ENABLED && api.hasMealGuidanceConsent();
            guidanceSessionValid = guided ? api.mealGuidanceValidity() : null;
            stage = Stage.SEARCHING; result = PlacesResult.empty(); selected = null; legacyFallback = false; emit();
            Call<?> dispatched = api.nearbyRestaurantRecommendations(latitude, longitude, searchRadius, 8, guided, new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject response) {
                    if (currentSearch(generation)) received(response);
                }
                @Override public void onError(ApiError failure) {
                    if (!currentSearch(generation)) {
                        finishObsoleteSessionSearch(api, generation);
                        return;
                    }
                    if (failure.status == 404) {
                        legacyFallback = true;
                        request = api.nearbyRestaurants(latitude, longitude, searchRadius, 8, new HealthGateway.Callback<JsonObject>() {
                            @Override public void onSuccess(JsonObject response) { if (currentSearch(generation)) received(response); }
                            @Override public void onError(ApiError error) {
                                if (currentSearch(generation)) searchFailed(error);
                                else finishObsoleteSessionSearch(api, generation);
                            }
                        });
                    } else searchFailed(failure);
                }
            });
            if (currentSearch(generation)) request = dispatched;
            else if (dispatched != null) dispatched.cancel();
        }
        private boolean currentSearch(int generation) {
            return !cleared && consented && searchGeneration == generation && stage == Stage.SEARCHING
                    && searchSessionValid != null && searchSessionValid.getAsBoolean()
                    && (guidanceSessionValid == null || guidanceSessionValid.getAsBoolean());
        }
        private void finishObsoleteSessionSearch(HealthGateway api, int generation) {
            if (cleared || !consented || searchGeneration != generation || stage != Stage.SEARCHING
                    || searchSessionValid == null || searchSessionValid.getAsBoolean()) return;
            if (!api.hasSession()) searchFailed(new ApiError(401, "UNAUTHORIZED", "다시 로그인해 주세요."));
            else {
                // The new account/session keeps no payload from this search and is never left busy.
                cancelSearch(); guidanceSessionValid = null;
                stage = Stage.READY; emit();
            }
        }
        void cancelSearch() {
            discardComparison();
            searchGeneration++;
            if (request != null) request.cancel(); request = null;
        }
        void withdrawMealGuidance() {
            cancelSearch(); guidanceSessionValid = null; searchSessionValid = null;
            result = result.withoutMealGuidance();
            selected = result.places.isEmpty() ? null : result.places.get(0);
            if (stage == Stage.SEARCHING) stage = result.places.isEmpty() ? Stage.READY : Stage.RESULTS;
        }
        private void received(JsonObject response) {
            if (cleared) return;
            request = null; result = PlacesResult.parse(response);
            // A response cannot expand the accepted purpose. Ordinary/legacy searches never
            // retain automatic annotations, even if an incompatible server includes them.
            if ((guidanceSessionValid == null || !guidanceSessionValid.getAsBoolean())
                    && (result.mealGuidance.ready() || "COMPARED".equals(result.menuPersonalization.status)))
                result = result.withoutMealGuidance();
            selected = result.places.isEmpty() ? null : result.places.get(0);
            revision++; stage = Stage.RESULTS; emit();
        }
        private void searchFailed(ApiError failure) {
            if (cleared) return;
            request = null;
            stage = failure.isUnauthorized() ? Stage.UNAUTHORIZED : Stage.ERROR;
            error = failure.status == 503 ? "주변 식당 정보를 지금 제공할 수 없어요. 잠시 뒤 다시 시도해 주세요."
                    : failure.status == 0 ? "서버에 연결하지 못했어요. 네트워크를 확인하고 다시 시도해 주세요."
                    : "주변 식당 정보를 가져오지 못했어요. 잠시 뒤 다시 시도해 주세요.";
            emit();
        }
        @Override protected void onCleared() {
            cleared = true; cancelSearch();
            latitude = longitude = Double.NaN; result = PlacesResult.empty(); selected = null;
        }
    }

    /** Detached, typed in-memory result; never serialized or assigned to saved state. */
    static final class PlacesResult {
        final String attribution, ranking;
        final List<Place> places;
        final Personalization personalization;
        final RecommendationPolicy policy;
        final MealGuidance mealGuidance;
        final MenuComparisonResult menuPersonalization;
        PlacesResult(String attribution, List<Place> places) { this(attribution, "DISTANCE", null, places); }
        PlacesResult(String attribution, String ranking, Personalization personalization, List<Place> places) {
            this(attribution, ranking, personalization, null, places);
        }
        PlacesResult(String attribution, String ranking, Personalization personalization, RecommendationPolicy policy, List<Place> places) {
            this(attribution, ranking, personalization, policy, places, MealGuidance.empty());
        }
        PlacesResult(String attribution, String ranking, Personalization personalization, RecommendationPolicy policy, List<Place> places, MealGuidance mealGuidance) {
            this(attribution, ranking, personalization, policy, places, mealGuidance, MenuComparisonResult.empty());
        }
        PlacesResult(String attribution, String ranking, Personalization personalization, RecommendationPolicy policy,
                     List<Place> places, MealGuidance mealGuidance, MenuComparisonResult menuPersonalization) {
            this.attribution = attribution; this.ranking = ranking; this.personalization = personalization;
            this.policy = policy;
            this.mealGuidance = mealGuidance;
            this.menuPersonalization = menuPersonalization;
            this.places = Collections.unmodifiableList(new ArrayList<>(places));
        }
        static PlacesResult empty() { return new PlacesResult("", Collections.emptyList()); }
        String mealSummary() {
            if ("COMPARED".equals(menuPersonalization.status) && !menuPersonalization.rankings.isEmpty())
                return "목표와 최근 기록을 참고해 메뉴를 골랐어요.";
            if (mealGuidance.ready()) return "최근 기록을 참고해 식사 선택 방향을 정했어요.";
            return mealGuidance.fallbackSummary();
        }
        PlacesResult withoutMealGuidance() {
            List<Place> ordinary = new ArrayList<>();
            for (Place place : places) ordinary.add(place.withoutMealGuidance());
            // The previous provider order is not recoverable from a personalized response.
            // Remove its ranking immediately; a fresh ordinary search can restore Google order.
            ordinary.sort(Comparator.comparingDouble(place -> Double.isFinite(place.distanceMeters) ? place.distanceMeters : Double.POSITIVE_INFINITY));
            return new PlacesResult(attribution, "DISTANCE", personalization, policy, ordinary);
        }
        static PlacesResult parse(JsonObject object) {
            List<Place> places = new ArrayList<>();
            if (object != null && object.has("restaurants") && object.get("restaurants").isJsonArray())
                for (JsonElement element : object.getAsJsonArray("restaurants")) if (element.isJsonObject()) {
                    Place place = Place.parse(element.getAsJsonObject()); if (place != null) places.add(place);
                }
            String ranking = value(object, "ranking");
            MealGuidance mealGuidance = MealGuidance.parse(object(object, "mealGuidance"));
            MenuComparisonResult menuPersonalization = MenuComparisonResult.parseAutomatic(object(object, "menuPersonalization"), places);
            for (int index = 0; index < places.size(); index++) {
                Place place = places.get(index);
                boolean hasSelectedMenu = false;
                for (Menu menu : place.menus) if (menuPersonalization.forRef(menu.comparisonRef) != null) hasSelectedMenu = true;
                if (("TYPE_GUIDANCE".equals(place.recommendationBasis) && !mealGuidance.ready())
                        || ("RECORD_MENU_GUIDANCE".equals(place.recommendationBasis) && !hasSelectedMenu))
                    places.set(index, place.withoutMealGuidance());
            }
            if (!mealGuidance.ready() && "MEAL_GUIDANCE_TYPES".equals(ranking)) ranking = "POPULARITY";
            if (!"COMPARED".equals(menuPersonalization.status) && "PERSONALIZED_MENU_CHOICES".equals(ranking))
                ranking = "DISTANCE";
            if (!"PERSONALIZED_MENU_REFERENCE".equals(ranking) && !"DISCOVERY_BALANCED".equals(ranking) && !"POPULARITY".equals(ranking)
                    && !"MEAL_GUIDANCE_TYPES".equals(ranking) && !"PERSONALIZED_MENU_CHOICES".equals(ranking))
                places.sort(Comparator.comparingDouble(place -> Double.isFinite(place.distanceMeters) ? place.distanceMeters : Double.POSITIVE_INFINITY));
            JsonObject personalization = object(object, "personalization");
            JsonObject policy = object(object, "policy");
            return new PlacesResult(value(object, "attribution"), ranking.isEmpty() ? "DISTANCE" : ranking,
                    personalization == null ? null : new Personalization(personalization),
                    policy == null ? null : new RecommendationPolicy(policy), places, mealGuidance, menuPersonalization);
        }
    }

    static final class MealDirection {
        final String id, title, reason;
        MealDirection(String id, String title, String reason) { this.id = id; this.title = title; this.reason = reason; }
    }
    static final class MealGuidance {
        final String status, summary;
        final List<MealDirection> directions;
        final List<String> limitations;
        MealGuidance(String status, String summary, List<MealDirection> directions) {
            this(status, summary, directions, Collections.emptyList());
        }
        MealGuidance(String status, String summary, List<MealDirection> directions, List<String> limitations) {
            this.status = status; this.summary = summary; this.directions = Collections.unmodifiableList(new ArrayList<>(directions));
            this.limitations = Collections.unmodifiableList(new ArrayList<>(limitations));
        }
        static MealGuidance empty() { return new MealGuidance("NOT_CONSENTED", "", Collections.emptyList()); }
        boolean ready() { return "READY".equals(status) && !directions.isEmpty(); }
        String displaySummary() {
            if (!ready()) return fallbackSummary();
            List<String> titles = new ArrayList<>(), reasons = new ArrayList<>();
            for (MealDirection direction : directions) {
                titles.add(direction.title);
                if (!direction.reason.trim().isEmpty()) reasons.add(direction.reason.trim());
            }
            String directionTitles = String.join(" · ", titles);
            if (summary.trim().isEmpty() || summary.trim().equals(directionTitles))
                return reasons.isEmpty() ? directionTitles : String.join(" ", reasons);
            return summary;
        }
        String fallbackSummary() {
            if ("INSUFFICIENT_RECORDS".equals(status)) return "저장 목표를 확인하면 식사 선택 안내를 받을 수 있어요. 지금은 일반 검색을 이용해 주세요.";
            if ("UNAVAILABLE".equals(status)) return "식사 선택 안내를 잠시 제공할 수 없어요. 주변 식당은 계속 둘러볼 수 있어요.";
            return "주변 식당을 둘러보고 원하는 메뉴를 선택해 보세요.";
        }
        static MealGuidance parse(JsonObject data) {
            if (data == null) return empty();
            String status = value(data, "status");
            if (!"READY".equals(status)) return new MealGuidance(status, "", Collections.emptyList());
            List<MealDirection> directions = new ArrayList<>(); Set<String> ids = new LinkedHashSet<>();
            JsonElement selections = data.get("directions");
            if (selections == null || !selections.isJsonArray() || selections.getAsJsonArray().size() > 2) return empty();
            for (JsonElement item : selections.getAsJsonArray()) {
                if (!item.isJsonObject()) return empty();
                JsonObject selection = item.getAsJsonObject(); String id = value(selection, "id");
                if (!("BALANCED_MEAL".equals(id) || "PROTEIN_OPTIONS".equals(id) || "FLEXIBLE_PORTION".equals(id)
                        || "EXERCISE_RECOVERY".equals(id)) || !ids.add(id)) return empty();
                String title = textual(selection, "title"), reason = textual(selection, "reason");
                if (title.isEmpty() || title.length() > 160 || reason.length() > 1500) return empty();
                directions.add(new MealDirection(id, title, reason));
            }
            String summary = textual(data, "summary");
            return new MealGuidance("READY", summary.length() > 1500 ? "목표와 기록을 참고한 식사 선택 안내예요." : summary, directions,
                    limitedStrings(data, "limitations", 5, 1000));
        }
    }

    static final class RecommendationPolicy {
        final String version;
        final List<String> criteria;
        final int verifiedMenuRestaurantCount, comparedMenuRestaurantCount;
        RecommendationPolicy(JsonObject data) {
            version = value(data, "version"); criteria = limitedStrings(data, "criteria", 8, 1000);
            verifiedMenuRestaurantCount = integer(data, "verifiedMenuRestaurantCount");
            comparedMenuRestaurantCount = integer(data, "comparedMenuRestaurantCount");
        }
    }

    static final class Place {
        final String placeId, name, address, googleMapsUri, menuAvailability, menuGuide;
        final double distanceMeters, latitude, longitude;
        final List<Attribution> attributions;
        final List<String> types, typeHints;
        final List<Menu> menus;
        final double rating;
        final int userRatingCount;
        final List<Photo> photos;
        final String recommendationTier;
        final List<String> recommendationReasons;
        final String recommendationBasis;
        final List<String> orderingTips;
        Place(String placeId, String name, String address, String googleMapsUri, double distanceMeters, double latitude, double longitude, List<Attribution> attributions) {
            this(placeId, name, address, googleMapsUri, distanceMeters, latitude, longitude, attributions,
                    Collections.emptyList(), Collections.emptyList(), "UNAVAILABLE", "", Collections.emptyList());
        }
        Place(String placeId, String name, String address, String googleMapsUri, double distanceMeters, double latitude, double longitude,
              List<Attribution> attributions, List<String> types, List<String> typeHints, String menuAvailability, String menuGuide, List<Menu> menus) {
            this(placeId, name, address, googleMapsUri, distanceMeters, latitude, longitude, attributions, types, typeHints,
                    menuAvailability, menuGuide, menus, Double.NaN, -1, Collections.emptyList(), "", Collections.emptyList());
        }
        Place(String placeId, String name, String address, String googleMapsUri, double distanceMeters, double latitude, double longitude,
              List<Attribution> attributions, List<String> types, List<String> typeHints, String menuAvailability, String menuGuide, List<Menu> menus,
              double rating, int userRatingCount, List<Photo> photos, String recommendationTier, List<String> recommendationReasons) {
            this(placeId, name, address, googleMapsUri, distanceMeters, latitude, longitude, attributions, types, typeHints,
                    menuAvailability, menuGuide, menus, rating, userRatingCount, photos, recommendationTier, recommendationReasons,
                    hasVerifiedMenu(menus) ? "VERIFIED_MENU" : "GENERAL_DISCOVERY", Collections.emptyList());
        }
        Place(String placeId, String name, String address, String googleMapsUri, double distanceMeters, double latitude, double longitude,
              List<Attribution> attributions, List<String> types, List<String> typeHints, String menuAvailability, String menuGuide, List<Menu> menus,
              double rating, int userRatingCount, List<Photo> photos, String recommendationTier, List<String> recommendationReasons,
              String recommendationBasis, List<String> orderingTips) {
            this.placeId = placeId; this.name = name; this.address = address; this.googleMapsUri = googleMapsUri;
            this.distanceMeters = distanceMeters; this.latitude = latitude; this.longitude = longitude;
            this.attributions = Collections.unmodifiableList(new ArrayList<>(attributions));
            this.types = types; this.typeHints = typeHints; this.menuAvailability = menuAvailability; this.menuGuide = menuGuide;
            this.menus = Collections.unmodifiableList(new ArrayList<>(menus));
            this.rating = rating; this.userRatingCount = userRatingCount;
            this.photos = Collections.unmodifiableList(new ArrayList<>(photos));
            this.recommendationBasis = "TYPE_GUIDANCE".equals(recommendationBasis) ? "TYPE_GUIDANCE"
                    : "RECORD_MENU_GUIDANCE".equals(recommendationBasis) && "AVAILABLE".equals(menuAvailability)
                    && hasEligibleMenu(menus) ? "RECORD_MENU_GUIDANCE"
                    : "VERIFIED_MENU".equals(recommendationBasis) && hasVerifiedMenu(menus) ? "VERIFIED_MENU" : "GENERAL_DISCOVERY";
            this.recommendationReasons = "RECORD_MENU_GUIDANCE".equals(recommendationBasis)
                    && !"RECORD_MENU_GUIDANCE".equals(this.recommendationBasis) ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(recommendationReasons));
            this.recommendationTier = "RECORD_MENU_GUIDANCE".equals(this.recommendationBasis) ? "RECORD_MENU_GUIDANCE"
                    : "AVAILABLE".equals(menuAvailability) ? tier(recommendationTier, menus) : "DISCOVERY_ONLY";
            this.orderingTips = "TYPE_GUIDANCE".equals(this.recommendationBasis) || "RECORD_MENU_GUIDANCE".equals(this.recommendationBasis)
                    ? Collections.unmodifiableList(new ArrayList<>(orderingTips)) : Collections.emptyList();
        }
        Place withoutMealGuidance() {
            if (!"TYPE_GUIDANCE".equals(recommendationBasis) && !"RECORD_MENU_GUIDANCE".equals(recommendationBasis)) return this;
            return new Place(placeId, name, address, googleMapsUri, distanceMeters, latitude, longitude, attributions, types, typeHints,
                    menuAvailability, menuGuide, menus, rating, userRatingCount, photos, recommendationTier, Collections.emptyList(),
                    hasVerifiedMenu(menus) ? "VERIFIED_MENU" : "GENERAL_DISCOVERY", Collections.emptyList());
        }
        boolean hasBrandStandardMenus() {
            for (Menu menu : menus) if (menu.brandStandard()) return true;
            return false;
        }
        static Place parse(JsonObject object) {
            String name = value(object, "name"); if (name.isEmpty()) return null;
            List<Attribution> attributions = new ArrayList<>();
            if (object.has("attributions") && object.get("attributions").isJsonArray())
                for (JsonElement item : object.getAsJsonArray("attributions")) if (item.isJsonObject())
                    attributions.add(new Attribution(value(item.getAsJsonObject(), "provider"), value(item.getAsJsonObject(), "providerUri")));
            double distance = number(object, "distanceMeters"); if (distance < 0) distance = Double.NaN;
            double latitude = number(object, "latitude"), longitude = number(object, "longitude");
            if (!validCoordinates(latitude, longitude)) latitude = longitude = Double.NaN;
            List<Menu> menus = new ArrayList<>();
            if (object.has("recommendedMenus") && object.get("recommendedMenus").isJsonArray())
                for (JsonElement element : object.getAsJsonArray("recommendedMenus")) if (element.isJsonObject()) {
                    Menu menu = Menu.parse(element.getAsJsonObject()); if (menu != null && menus.size() < 3) menus.add(menu);
                }
            double rating = numeric(object, "rating");
            if (rating < 1 || rating > 5) rating = Double.NaN;
            List<Photo> photos = new ArrayList<>();
            if (object.has("photos") && object.get("photos").isJsonArray())
                for (JsonElement element : object.getAsJsonArray("photos")) if (element.isJsonObject() && photos.isEmpty()) {
                    Photo photo = Photo.parse(element.getAsJsonObject(), value(object, "placeId")); if (photo != null) photos.add(photo);
                }
            return new Place(value(object, "placeId"), name, value(object, "address"), value(object, "googleMapsUri"), distance, latitude, longitude, attributions,
                    strings(object, "types"), strings(object, "typeHints"), value(object, "menuAvailability"), value(object, "menuGuide"), menus,
                    rating, integer(object, "userRatingCount"), photos, value(object, "recommendationTier"), limitedStrings(object, "recommendationReasons", 8, 1000),
                    object.has("recommendationBasis") ? value(object, "recommendationBasis") : hasVerifiedMenu(menus) ? "VERIFIED_MENU" : "GENERAL_DISCOVERY",
                    limitedStrings(object, "orderingTips", 3, 1000));
        }
        private static String tier(String supplied, List<Menu> menus) {
            if (!hasVerifiedMenu(menus)) return "DISCOVERY_ONLY";
            if ("VERIFIED_MENU_MATCH".equals(supplied)) for (Menu menu : menus)
                if ("KNOWN".equals(menu.portionStatus) && Double.isFinite(menu.calories)) return "VERIFIED_MENU_MATCH";
            return "VERIFIED_MENU_AVAILABLE";
        }
        private static boolean hasVerifiedMenu(List<Menu> menus) {
            for (Menu menu : menus) if (!menu.developmentPreview) return true;
            return false;
        }
        private static boolean hasEligibleMenu(List<Menu> menus) {
            for (Menu menu : menus) if (menu.eligibleComparisonRef()) return true;
            return false;
        }
        static boolean validCoordinates(double latitude, double longitude) { return Double.isFinite(latitude) && Double.isFinite(longitude) && latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180; }
    }

    static final class Photo {
        final String photoName, googleMapsUri;
        final List<PhotoAuthor> authors;
        Photo(String photoName, String googleMapsUri, List<PhotoAuthor> authors) {
            this.photoName = photoName; this.googleMapsUri = googleMapsUri;
            this.authors = Collections.unmodifiableList(new ArrayList<>(authors));
        }
        static Photo parse(JsonObject data, String placeId) {
            String name = textual(data, "photoName");
            String source = textual(data, "googleMapsUri");
            if (placeId.isEmpty() || name.length() > 4096 || !name.matches("places/[A-Za-z0-9_-]{1,200}/photos/[A-Za-z0-9_-]{1,2048}")
                    || !name.startsWith("places/" + placeId + "/photos/") || !MapLinks.isGoogleMapsHttps(source)
                    || !data.has("authorAttributions") || !data.get("authorAttributions").isJsonArray()) return null;
            List<PhotoAuthor> authors = new ArrayList<>();
            if (data.getAsJsonArray("authorAttributions").size() > 10) return null;
            for (JsonElement element : data.getAsJsonArray("authorAttributions")) {
                if (!element.isJsonObject()) return null;
                String displayName = textual(element.getAsJsonObject(), "displayName");
                if (displayName.isEmpty() || displayName.length() > 300) return null;
                JsonElement uriValue = element.getAsJsonObject().get("uri");
                if (uriValue != null && !uriValue.isJsonNull() && (!uriValue.isJsonPrimitive() || !uriValue.getAsJsonPrimitive().isString())) return null;
                String uri = textual(element.getAsJsonObject(), "uri");
                if (uri.startsWith("//")) {
                    uri = "https:" + uri;
                    if (!MapLinks.isGoogleMapsHttps(uri)) return null;
                }
                if (!uri.isEmpty()) {
                    String safe = MenuSourceLinks.safeUrl(uri); if (safe == null) return null; uri = safe;
                }
                authors.add(new PhotoAuthor(displayName, uri));
            }
            return new Photo(name, source, authors);
        }
        String authorLabel() {
            if (authors.isEmpty()) return "Google Maps";
            List<String> names = new ArrayList<>(); for (PhotoAuthor author : authors) names.add(author.displayName);
            return String.join(" · ", names);
        }
    }

    static final class PhotoAuthor {
        final String displayName, uri;
        PhotoAuthor(String displayName, String uri) { this.displayName = displayName; this.uri = uri; }
    }

    static final class Personalization {
        final String status, asOfDate, latestWeightDate, proteinComparisonBasis;
        final double dailyCalorieGoal, latestWeight, goalWeight;
        final TodayRecords today;
        final RecentRecords recent;
        final List<String> guidance, limitations;
        final JsonObject detailContext;
        Personalization(JsonObject data) {
            status = value(data, "status"); asOfDate = value(data, "asOfDate"); latestWeightDate = value(data, "latestWeightDate");
            proteinComparisonBasis = value(data, "proteinComparisonBasis"); dailyCalorieGoal = nonnegative(data, "dailyCalorieGoal");
            latestWeight = nonnegative(data, "latestWeight"); goalWeight = nonnegative(data, "goalWeight");
            today = new TodayRecords(object(data, "today")); recent = new RecentRecords(object(data, "recent"));
            guidance = strings(data, "guidance"); limitations = strings(data, "limitations");
            JsonObject suppliedContext = object(data, "diningRecordContext");
            detailContext = suppliedContext == null ? new JsonObject() : suppliedContext.deepCopy();
        }
    }

    static final class TodayRecords {
        final Boolean foodRecorded, exerciseRecorded;
        final double foodRecordCount, calories, carbohydrate, protein, fat, exerciseMinutes;
        TodayRecords(JsonObject data) {
            foodRecorded = bool(data, "foodRecorded"); exerciseRecorded = bool(data, "exerciseRecorded");
            foodRecordCount = nonnegative(data, "foodRecordCount");
            // Absent food is not zero intake, even if an incompatible response includes zero totals.
            calories = Boolean.TRUE.equals(foodRecorded) ? nonnegative(data, "calories") : Double.NaN;
            carbohydrate = Boolean.TRUE.equals(foodRecorded) ? nonnegative(data, "carbohydrate") : Double.NaN;
            protein = Boolean.TRUE.equals(foodRecorded) ? nonnegative(data, "protein") : Double.NaN;
            fat = Boolean.TRUE.equals(foodRecorded) ? nonnegative(data, "fat") : Double.NaN;
            exerciseMinutes = Boolean.TRUE.equals(exerciseRecorded) ? nonnegative(data, "exerciseMinutes") : Double.NaN;
        }
    }

    static final class RecentRecords {
        final String startDate, endDate;
        final double days, foodRecordedDays, averageCalories, averageCarbohydrate, averageProtein, averageFat, exerciseRecordedDays, exerciseMinutes;
        RecentRecords(JsonObject data) {
            startDate = value(data, "startDate"); endDate = value(data, "endDate"); days = nonnegative(data, "days");
            foodRecordedDays = nonnegative(data, "foodRecordedDays"); exerciseRecordedDays = nonnegative(data, "exerciseRecordedDays");
            averageCalories = finitePositive(foodRecordedDays) ? nonnegative(data, "averageCaloriesPerRecordedDay") : Double.NaN;
            averageCarbohydrate = finitePositive(foodRecordedDays) ? nonnegative(data, "averageCarbohydratePerRecordedDay") : Double.NaN;
            averageProtein = finitePositive(foodRecordedDays) ? nonnegative(data, "averageProteinPerRecordedDay") : Double.NaN;
            averageFat = finitePositive(foodRecordedDays) ? nonnegative(data, "averageFatPerRecordedDay") : Double.NaN;
            exerciseMinutes = finitePositive(exerciseRecordedDays) ? nonnegative(data, "exerciseMinutes") : Double.NaN;
        }
    }

    /** Detached comparison annotations only: never alters restaurant ordering or official menu facts. */
    static final class MenuComparisonResult {
        final String status;
        final int inputMenuCount, comparedMenuCount;
        final List<MenuComparisonRanking> rankings;
        MenuComparisonResult(String status, int inputMenuCount, int comparedMenuCount, List<MenuComparisonRanking> rankings) {
            this.status = status; this.inputMenuCount = inputMenuCount; this.comparedMenuCount = comparedMenuCount;
            this.rankings = Collections.unmodifiableList(new ArrayList<>(rankings));
        }
        static MenuComparisonResult empty() { return new MenuComparisonResult("UNAVAILABLE", 0, 0, Collections.emptyList()); }
        MenuComparisonRanking forRef(String ref) {
            if (ref == null || ref.isEmpty()) return null;
            for (MenuComparisonRanking ranking : rankings) if (ranking.comparisonRef.equals(ref)) return ranking;
            return null;
        }
        static MenuComparisonResult parse(JsonObject response, List<String> allowedRefs) {
            return parse(response, allowedRefs, false);
        }
        static MenuComparisonResult parseAutomatic(JsonObject response, List<Place> places) {
            Set<String> refs = new LinkedHashSet<>();
            for (Place place : places) for (Menu menu : place.menus)
                if (menu.eligibleComparisonRef()) refs.add(menu.comparisonRef);
            MenuComparisonResult result = parse(response, new ArrayList<>(refs), true);
            for (MenuComparisonRanking ranking : result.rankings) {
                // v2 has an explicit evidence basis. Names-only facts cannot become nutrition facts.
                if (ranking.comparisonBasis.isEmpty()) return empty();
                for (Place place : places) for (Menu menu : place.menus)
                    if (menu.comparisonRef.equals(ranking.comparisonRef) && "NUTRITION".equals(ranking.comparisonBasis)
                            && (!"KNOWN".equals(menu.portionStatus) || menu.portion.isEmpty() || !menu.hasPublishedNutrition())) return empty();
            }
            return result;
        }
        private static MenuComparisonResult parse(JsonObject response, List<String> allowedRefs, boolean automatic) {
            if (response == null) return empty();
            String status = textual(response, "status");
            if ("NO_USEFUL_SELECTION".equals(status)) {
                // A valid empty selection is a normal result, not missing menu coverage or
                // provider failure. No display refs are needed for an automatic empty outcome.
                int input = integer(response, "inputMenuCount"), compared = integer(response, "comparedMenuCount");
                JsonElement selections = response.get("rankings");
                if (!"OPENAI".equals(textual(response, "provider")) || input < 1 || input > 60 || compared != 0
                        || selections == null || !selections.isJsonArray() || selections.getAsJsonArray().size() != 0) return empty();
                if (!automatic && (allowedRefs == null || allowedRefs.isEmpty() || allowedRefs.size() > 60 || input > allowedRefs.size())) return empty();
                return new MenuComparisonResult(status, input, 0, Collections.emptyList());
            }
            // A normal no-menu/disabled outcome needs no selected references. Preserve it
            // instead of presenting missing catalog coverage as a provider failure.
            if (automatic && ("DISABLED".equals(status) || "NOT_CONSENTED".equals(status)
                    || "NO_ELIGIBLE_MENUS".equals(status) || "REVIEW_REQUIRED".equals(status) || "UNAVAILABLE".equals(status)))
                return new MenuComparisonResult(status, 0, 0, Collections.emptyList());
            if (allowedRefs == null || allowedRefs.isEmpty() || allowedRefs.size() > 60) return empty();
            if ("UNAVAILABLE".equals(status) || "NO_ELIGIBLE_MENUS".equals(status) || "REVIEW_REQUIRED".equals(status))
                return new MenuComparisonResult(status, 0, 0, Collections.emptyList());
            if (!"COMPARED".equals(status) || !"OPENAI".equals(textual(response, "provider"))) return empty();
            int input = integer(response, "inputMenuCount"), compared = integer(response, "comparedMenuCount");
            // Automatic choices may compare a broader candidate pool before the final cards
            // are selected. Only selected refs must exist in the displayed, approved menus.
            if (input < 1 || input > (automatic ? 60 : allowedRefs.size()) || compared < 1 || compared > input) return empty();
            JsonElement array = response.get("rankings");
            if (array == null || !array.isJsonArray() || array.getAsJsonArray().size() < 1 || array.getAsJsonArray().size() > 3) return empty();
            Set<String> allowed = new LinkedHashSet<>(allowedRefs), seen = new LinkedHashSet<>();
            List<MenuComparisonRanking> rankings = new ArrayList<>();
            for (JsonElement item : array.getAsJsonArray()) {
                if (!item.isJsonObject()) return empty();
                JsonObject data = item.getAsJsonObject();
                String ref = textual(data, "comparisonRef");
                if (!ref.matches("[0-9a-f]{64}") || !allowed.contains(ref) || !seen.add(ref)) return empty();
                String basis = "";
                if (data.has("comparisonBasis")) {
                    JsonElement supplied = data.get("comparisonBasis");
                    if (supplied == null || !supplied.isJsonPrimitive() || !supplied.getAsJsonPrimitive().isString()) return empty();
                    basis = supplied.getAsString();
                    if (!"MENU_NAME".equals(basis) && !"NUTRITION".equals(basis)) return empty();
                }
                List<String> reasons = comparisonLines(data, "reasons", true, 5);
                List<String> limitations = comparisonLines(data, "limitations", false, 3);
                if (reasons == null || limitations == null) return empty();
                rankings.add(new MenuComparisonRanking(ref, rankings.size() + 1, basis, reasons, limitations,
                        MenuRecommendationExplanation.parse(data.get("explanation"))));
            }
            if (rankings.size() > compared) return empty();
            return new MenuComparisonResult(status, input, compared, rankings);
        }
        private static List<String> comparisonLines(JsonObject data, String key, boolean required, int maximum) {
            JsonElement value = data.get(key);
            if (value == null || value.isJsonNull()) return required ? null : Collections.emptyList();
            if (!value.isJsonArray() || value.getAsJsonArray().size() > maximum) return null;
            List<String> lines = new ArrayList<>();
            for (JsonElement item : value.getAsJsonArray()) {
                if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) return null;
                String line = item.getAsString().trim();
                if (line.isEmpty() || line.codePointCount(0, line.length()) > 500 || line.chars().anyMatch(character -> Character.isISOControl(character) && character != '\n')) {
                    return null;
                }
                lines.add(line);
            }
            return required && lines.isEmpty() ? null : Collections.unmodifiableList(lines);
        }
    }

    static final class MenuComparisonRanking {
        final String comparisonRef, comparisonBasis;
        final int priority;
        final List<String> reasons, limitations;
        final MenuRecommendationExplanation explanation;
        MenuComparisonRanking(String ref, int priority, List<String> reasons, List<String> limitations) {
            this(ref, priority, "", reasons, limitations);
        }
        MenuComparisonRanking(String ref, int priority, String basis, List<String> reasons, List<String> limitations) {
            this(ref, priority, basis, reasons, limitations, null);
        }
        MenuComparisonRanking(String ref, int priority, String basis, List<String> reasons, List<String> limitations,
                              MenuRecommendationExplanation explanation) {
            this.comparisonRef = ref; this.priority = priority; this.comparisonBasis = basis;
            this.reasons = Collections.unmodifiableList(new ArrayList<>(reasons));
            this.limitations = Collections.unmodifiableList(new ArrayList<>(limitations));
            this.explanation = explanation;
        }
        String priorityLabel() { return ("MENU_NAME".equals(comparisonBasis) ? "메뉴명 기준 참고" : "내 기록 비교") + " · " + priority + "순위"; }
        String personalizationLabel() { return ("MENU_NAME".equals(comparisonBasis) ? "메뉴명 참고" : "기록 기반 추천") + " · " + priority + "순위"; }
        String detailText() {
            StringBuilder message = new StringBuilder();
            LinkedHashSet<String> shown = new LinkedHashSet<>();
            if (explanation != null) {
                message.append("이 메뉴를 고른 이유\n").append(explanation.summary).append("\n\n");
                shown.add(explanation.summary);
            }
            LinkedHashSet<String> calculations = new LinkedHashSet<>();
            if (explanation != null) calculations.addAll(explanation.details);
            calculations.addAll(reasons);
            calculations.removeAll(shown);
            if (!calculations.isEmpty()) {
                message.append("비교에 사용한 사실\n");
                for (String line : calculations) { message.append("• ").append(line).append("\n\n"); shown.add(line); }
            }
            LinkedHashSet<String> cautions = new LinkedHashSet<>();
            if (explanation != null) cautions.addAll(explanation.tradeoffs);
            cautions.addAll(limitations);
            if ("MENU_NAME".equals(comparisonBasis)) cautions.add("메뉴명만 참고한 안내예요. 영양값과 분량을 비교한 결과는 아니에요.");
            cautions.removeAll(shown);
            if (!cautions.isEmpty()) {
                message.append("참고할 점\n");
                for (String line : cautions) message.append("• ").append(line).append("\n\n");
            }
            return message.toString().trim();
        }
    }

    /** Optional server-owned relationship explanation; invalid additions retain legacy facts. */
    static final class MenuRecommendationExplanation {
        private static final Set<String> TYPES = new LinkedHashSet<>(java.util.Arrays.asList(
                "PROTEIN_PLAN_PROGRESS", "ACTIVITY_PROTEIN_PLAN", "CALORIE_PLAN_FIT", "ACTIVITY_CALORIE_PLAN", "NAME_VARIETY",
                "PROTEIN_ENERGY_TRADEOFF", "INFORMATION_LIMITED", "PREVIOUS_DAY_PROTEIN_PLAN", "PREVIOUS_DAY_VARIETY"));
        final String type, summary;
        final List<String> tradeoffs, details;
        private MenuRecommendationExplanation(String type, String summary, List<String> tradeoffs, List<String> details) {
            this.type = type; this.summary = summary;
            this.tradeoffs = Collections.unmodifiableList(new ArrayList<>(tradeoffs));
            this.details = Collections.unmodifiableList(new ArrayList<>(details));
        }
        static MenuRecommendationExplanation parse(JsonElement supplied) {
            if (supplied == null || !supplied.isJsonObject()) return null;
            JsonObject data = supplied.getAsJsonObject();
            String type = line(data.get("type"), 80), summary = line(data.get("summary"), 500);
            if (type == null || !TYPES.contains(type) || summary == null) return null;
            JsonElement values = data.get("tradeoffs");
            if (values == null || !values.isJsonArray() || values.getAsJsonArray().size() > 3) return null;
            List<String> tradeoffs = new ArrayList<>();
            for (JsonElement value : values.getAsJsonArray()) {
                String tradeoff = line(value, 300);
                if (tradeoff == null) return null;
                tradeoffs.add(tradeoff);
            }
            List<String> details = new ArrayList<>();
            JsonElement suppliedDetails = data.get("details");
            if (suppliedDetails != null) {
                if (!suppliedDetails.isJsonArray() || suppliedDetails.getAsJsonArray().size() > 4) return null;
                for (JsonElement value : suppliedDetails.getAsJsonArray()) {
                    String detail = line(value, 500);
                    if (detail == null) return null;
                    details.add(detail);
                }
            }
            return new MenuRecommendationExplanation(type, summary, tradeoffs, details);
        }
        private static String line(JsonElement supplied, int maximum) {
            if (supplied == null || !supplied.isJsonPrimitive() || !supplied.getAsJsonPrimitive().isString()) return null;
            String value = supplied.getAsString().trim();
            return value.isEmpty() || value.codePointCount(0, value.length()) > maximum
                    || value.chars().anyMatch(character -> Character.isISOControl(character) && character != '\n') ? null : value;
        }
    }

    static final class Menu {
        final String menuId, name, portion, portionStatus, nutritionStatus, sourceUrl, nutritionSourceUrl, checkedAt, expiresAt, comparisonRef, useBasis, menuScope, brandId;
        final double calories, carbohydrate, protein, fat;
        final boolean developmentPreview;
        final List<String> reasons;
        Menu(JsonObject data) {
            menuId = value(data, "menuId"); name = value(data, "name"); portion = value(data, "portion");
            // Older servers omit this additive field and must still provide a real portion.
            portionStatus = data.has("portionStatus") ? textual(data, "portionStatus") : "KNOWN";
            nutritionStatus = value(data, "nutritionStatus");
            JsonElement suppliedUseBasis = data.get("useBasis");
            useBasis = suppliedUseBasis != null && suppliedUseBasis.isJsonPrimitive() && suppliedUseBasis.getAsJsonPrimitive().isString()
                    ? suppliedUseBasis.getAsString() : "";
            // Missing scope is the pre-existing exact-branch contract. An explicit new scope
            // must be recognized, and a standard-brand menu needs its reviewed catalogue ID.
            JsonElement suppliedScope = data.get("menuScope");
            menuScope = !data.has("menuScope") ? "BRANCH_REVIEWED"
                    : suppliedScope != null && suppliedScope.isJsonPrimitive() && suppliedScope.getAsJsonPrimitive().isString()
                    ? suppliedScope.getAsString() : "";
            JsonElement suppliedBrand = data.get("brandId");
            brandId = suppliedBrand != null && suppliedBrand.isJsonPrimitive() && suppliedBrand.getAsJsonPrimitive().isString()
                    ? suppliedBrand.getAsString() : "";
            // Display the server marker in every build; hiding it in release would mislabel draft facts.
            developmentPreview = Boolean.TRUE.equals(bool(data, "developmentPreview")) || "DEVELOPMENT_PREVIEW".equals(useBasis);
            String suppliedRef = textual(data, "comparisonRef");
            // Missing fields retain legacy behavior. An explicit unsupported use scope never
            // grants comparison eligibility, even if an otherwise valid reference is supplied.
            boolean comparisonUseAllowed = (!data.has("useBasis") || "APPROVED_SOURCE".equals(useBasis) || publicFactsOnly())
                    && knownMenuScope();
            comparisonRef = !developmentPreview && comparisonUseAllowed && suppliedRef.matches("[0-9a-f]{64}") ? suppliedRef : "";
            String safe = MenuSourceLinks.safeUrl(value(data, "sourceUrl")); sourceUrl = safe == null ? "" : safe;
            // An explicit null is unpublished, not an invalid menu. Only absent fields use the legacy source.
            // Non-null supplied URLs still require validation; never hide an invalid destination.
            JsonElement nutritionSource = data.get("nutritionSourceUrl");
            nutritionSourceUrl = !data.has("nutritionSourceUrl") ? sourceUrl
                    : nutritionSource == null || nutritionSource.isJsonNull() ? ""
                    : MenuSourceLinks.safeUrl(textual(data, "nutritionSourceUrl"));
            checkedAt = value(data, "checkedAt"); expiresAt = value(data, "expiresAt");
            // Public facts do not authorize reproducing source prose. Generated comparison
            // explanations remain separate in MenuComparisonRanking, never in official facts.
            reasons = publicFactsOnly() || brandStandard() ? Collections.emptyList() : strings(data, "reasons");
            boolean hasNutrition = "SOURCE_REPORTED".equals(nutritionStatus) || "PARTIAL".equals(nutritionStatus);
            calories = hasNutrition ? nonnegative(data, "calories") : Double.NaN;
            carbohydrate = hasNutrition ? nonnegative(data, "carbohydrate") : Double.NaN;
            protein = hasNutrition ? nonnegative(data, "protein") : Double.NaN;
            fat = hasNutrition ? nonnegative(data, "fat") : Double.NaN;
        }
        boolean publicFactsOnly() { return "PUBLIC_FACTS_ONLY".equals(useBasis); }
        boolean brandStandard() { return "BRAND_STANDARD".equals(menuScope); }
        boolean knownMenuScope() {
            return "BRANCH_REVIEWED".equals(menuScope) || brandStandard() && brandId.matches("[A-Za-z0-9_.-]{1,80}");
        }
        boolean completeNutrition() { return Double.isFinite(calories) && Double.isFinite(carbohydrate) && Double.isFinite(protein) && Double.isFinite(fat); }
        boolean hasPublishedNutrition() { return Double.isFinite(calories) || Double.isFinite(carbohydrate) || Double.isFinite(protein) || Double.isFinite(fat); }
        boolean eligibleComparisonRef() {
            if (developmentPreview || comparisonRef.isEmpty() || !knownMenuScope()) return false;
            try { LocalDate today = LocalDate.now(); return !LocalDate.parse(checkedAt).isAfter(today) && !LocalDate.parse(expiresAt).isBefore(today); }
            catch (RuntimeException invalidDate) { return false; }
        }
        String previewLabel() { return developmentPreview ? "개발용 · 사용 검토 중" : ""; }
        String nutritionLabel() {
            if (developmentPreview) return "UNAVAILABLE".equals(nutritionStatus)
                    ? "영양 정보 미확인 · 사용 검토 중" : "개발용 영양 정보 · 사용 검토 중";
            return "SOURCE_REPORTED".equals(nutritionStatus) && completeNutrition()
                    ? "출처에 기재된 영양 정보" : "UNAVAILABLE".equals(nutritionStatus)
                    ? "영양 정보 미확인" : "일부 영양 정보만 확인";
        }
        static Menu parse(JsonObject data) {
            if (data == null || value(data, "name").isEmpty()) return null;
            if (data.has("developmentPreview") && bool(data, "developmentPreview") == null) return null;
            String portionStatus = data.has("portionStatus") ? textual(data, "portionStatus") : "KNOWN";
            JsonElement portion = data.get("portion");
            if (portion != null && !portion.isJsonNull()
                    && (!portion.isJsonPrimitive() || !portion.getAsJsonPrimitive().isString())) {
                return null;
            }
            if ("KNOWN".equals(portionStatus)) {
                if (textual(data, "portion").isEmpty()) return null;
            } else if ("UNKNOWN".equals(portionStatus)) {
                if (!textual(data, "portion").isEmpty()) return null;
            } else return null;
            Menu menu = new Menu(data);
            if (!menu.knownMenuScope()) return null;
            JsonElement suppliedBrand = data.get("brandId");
            if (suppliedBrand != null && !suppliedBrand.isJsonNull()
                    && (!suppliedBrand.isJsonPrimitive() || !suppliedBrand.getAsJsonPrimitive().isString()
                    || !menu.brandId.matches("[A-Za-z0-9_.-]{1,80}"))) return null;
            if (menu.sourceUrl.isEmpty() || menu.nutritionSourceUrl == null) return null;
            try {
                LocalDate checked = LocalDate.parse(menu.checkedAt), expires = LocalDate.parse(menu.expiresAt), today = LocalDate.now();
                if (checked.isAfter(today) || expires.isBefore(today) || expires.isBefore(checked)) return null;
            } catch (RuntimeException invalidDate) { return null; }
            return menu;
        }
    }

    static final class Attribution {
        final String provider, uri;
        Attribution(String provider, String uri) { this.provider = provider; this.uri = uri; }
        String label() { return provider.isEmpty() ? uri : uri.isEmpty() ? provider : provider + "\n" + uri; }
    }

    private static String value(JsonObject object, String key) {
        if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive()) return "";
        try { return object.get(key).getAsString().trim(); } catch (RuntimeException invalid) { return ""; }
    }
    private static String textual(JsonObject data, String key) {
        JsonElement value = data == null ? null : data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString().trim() : "";
    }
    private static double number(JsonObject object, String key) {
        if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive()) return Double.NaN;
        try { double value = object.get(key).getAsDouble(); return Double.isFinite(value) ? value : Double.NaN; }
        catch (RuntimeException invalid) { return Double.NaN; }
    }
    private static double nonnegative(JsonObject object, String key) {
        double number = number(object, key); return number >= 0 ? number : Double.NaN;
    }
    private static double numeric(JsonObject object, String key) {
        JsonElement value = object == null ? null : object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? number(object, key) : Double.NaN;
    }
    private static int integer(JsonObject object, String key) {
        double value = numeric(object, key);
        return Double.isFinite(value) && value >= 0 && value <= Integer.MAX_VALUE && value == Math.rint(value) ? (int) value : -1;
    }
    private static JsonObject object(JsonObject data, String key) {
        return data != null && data.has(key) && data.get(key).isJsonObject() ? data.getAsJsonObject(key) : null;
    }
    private static Boolean bool(JsonObject data, String key) {
        JsonElement value = data == null ? null : data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() ? value.getAsBoolean() : null;
    }
    private static List<String> strings(JsonObject data, String key) {
        List<String> result = new ArrayList<>();
        JsonElement values = data == null ? null : data.get(key);
        if (values != null && values.isJsonArray()) for (JsonElement value : values.getAsJsonArray())
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && !value.getAsString().trim().isEmpty())
                result.add(value.getAsString().trim());
        return Collections.unmodifiableList(result);
    }
    private static List<String> limitedStrings(JsonObject data, String key, int maximum, int maxLength) {
        List<String> result = new ArrayList<>();
        for (String value : strings(data, key)) if (value.length() <= maxLength && result.size() < maximum) result.add(value);
        return Collections.unmodifiableList(result);
    }
}
