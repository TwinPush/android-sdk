package com.twincoders.twinpush.sdk;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.sqlite.SQLiteException;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings.Secure;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.gms.common.GoogleApiAvailabilityLight;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import com.twincoders.twinpush.sdk.services.HmsStatus;
import com.twincoders.twinpush.sdk.communications.TwinPushRequestFactory;
import com.twincoders.twinpush.sdk.communications.pinning.PinningRuntime;
import com.twincoders.twinpush.sdk.communications.pinning.PinningController;
import com.twincoders.twinpush.sdk.communications.TwinRequest.DefaultListener;
import com.twincoders.twinpush.sdk.communications.requests.TwinPushRequest;
import com.twincoders.twinpush.sdk.communications.requests.notifications.GetInboxRequest;
import com.twincoders.twinpush.sdk.communications.requests.notifications.GetInboxSummaryRequest;
import com.twincoders.twinpush.sdk.communications.requests.notifications.GetNotificationDetailsRequest;
import com.twincoders.twinpush.sdk.communications.requests.notifications.GetNotificationsRequest;
import com.twincoders.twinpush.sdk.communications.requests.notifications.GetNotificationsRequest.Listener;
import com.twincoders.twinpush.sdk.communications.requests.register.GetBadgeCountRequest;
import com.twincoders.twinpush.sdk.communications.requests.register.RegisterRequest;
import com.twincoders.twinpush.sdk.entities.InboxNotification;
import com.twincoders.twinpush.sdk.entities.LocationPrecision;
import com.twincoders.twinpush.sdk.entities.Platform;
import com.twincoders.twinpush.sdk.entities.PropertyType;
import com.twincoders.twinpush.sdk.entities.RegistrationInfo;
import com.twincoders.twinpush.sdk.entities.RegistrationMode;
import com.twincoders.twinpush.sdk.entities.TwinPushOptions;
import com.twincoders.twinpush.sdk.logging.Ln;
import com.twincoders.twinpush.sdk.logging.Strings;
import com.twincoders.twinpush.sdk.notifications.PushNotification;
import com.twincoders.twinpush.sdk.services.LocationChangeReceiver;
import com.twincoders.twinpush.sdk.services.RegistrationIntentReceiver;
import com.twincoders.twinpush.sdk.services.SilentPushReceiver;
import com.twincoders.twinpush.sdk.util.LastLocationFinder;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class DefaultTwinPushSDK extends TwinPushSDK implements LocationListener {

    /* Constants */
    private static final String PREF_REGISTRATION_HASH = "REGISTRATION_HASH";
    private static final String PREF_REGISTRATION_MODE = "REGISTRATION_MODE";
    private static final String PREF_DEVICE_ID = "DEVICE_ID";
    private static final String PREF_DEVICE_UDID = "DEVICE_UDID";
    private static final String PREF_DEVICE_ALIAS = "DEVICE_ALIAS";
    private static final String PREF_TWINPUSH_API_KEY = "TWINPUSH_TOKEN";
    private static final String PREF_TWINPUSH_APP_ID = "TWINPUSH_APP_ID";
    private static final String PREF_TWINPUSH_SUBDOMAIN = "TWINPUSH_SUBDOMAIN";
    private static final String PREF_TWINPUSH_CUSTOM_HOST = "TWINPUSH_CUSTOM_HOST";
    private static final String PREF_PUSH_ACK_ENABLED = "PUSH_ACK_ENABLED";
    private static final String PREF_PREFERRED_PLATFORM = "PREFERRED_PLATFORM";
    private static final String PREF_SILENT_RECEIVER = "PREF_SILENT_RECEIVER";
    private static final String DEFAULT_SUBDOMAIN = "app";
    private static final String DEFAULT_HOST = "https://%s.twinpush.com";
    // Location constants
    private static final String PREF_LOCATION_LATITUDE = "LOCATION_LATITUDE";
    private static final String PREF_LOCATION_LONGITUDE = "LOCATION_LONGITUDE";
    private static final String PREF_LOCATION_ALTITUDE = "LOCATION_ALTITUDE";
    private static final String PREF_LOCATION_PROVIDER = "LOCATION_PROVIDER";
    private static final String PREF_LOCATION_ACCURACY = "LOCATION_ACCURACY";
    private static final String PREF_LOCATION_TIME = "LOCATION_TIME";
    private static final String PREF_MONITOR_LOCATION_CHANGES = "MONITOR_LOCATION_CHANGES";
    private static final String PREF_LOCATION_MIN_UPDATE_TIME = "LOCATION_MIN_UPDATE_TIME";
    private static final String PREF_LOCATION_MIN_UPDATE_DISTANCE = "LOCATION_MIN_UPDATE_DISTANCE";

    /* Private properties */
    private final Context _context;
    private final List<Activity> openedActivities = new ArrayList<>();
    private final LastLocationFinder locationFinder;
    private TwinPushRequest registerRequest = null;
    private OnRegistrationListener registrationListener = null;

    /* Properties */
    private volatile Exception setupValidationFailure;

    /* Listeners */
    public interface GetTokenAndPlatformListener {
        void onResult(Platform platform, String token);
    }

    /* Private constructor */
    DefaultTwinPushSDK(Context context) {
        _context = context.getApplicationContext();
        locationFinder = new LastLocationFinder(context.getApplicationContext());
        locationFinder.setChangedLocationListener(this);
    }

    /* Public API Methods */

    @Override
    public void register() {
        this.register(null);
    }

    @Override
    public void register(String deviceAlias) {
        this.register(deviceAlias, null);
    }

    @Override
    public void register(final String deviceAlias, final OnRegistrationListener listener) {
        this.registrationListener = listener;
        // Run in background
        AsyncTask.execute(() -> {
            String appId = getAppId();
            if (appId != null) {
                // Make sure the device has the proper dependencies.
                // Only register if registration info has changed since last register
                getPlatformAndToken((platform, pushToken) -> {
                    String newDeviceAlias = deviceAlias != null ? deviceAlias : getDeviceAlias();
                    final RegistrationInfo info =
                            RegistrationInfo.fromContext(getContext(), platform,
                                    getDeviceUDID(), newDeviceAlias, pushToken);
                    info.printLog();
                    final String registrationHash = TwinPushPreferences.digest(info.toString());
                    if (!isDeviceRegistered() || !Strings.equals(registrationHash, getRegistrationHash())) {
                        Ln.d("Registration changed! Launching new registration request");
                        RegistrationMode registrationMode = getRegistrationMode();
                        Ln.d("Using registration mode: %s", registrationMode);
                        switch (registrationMode) {
                            case INTERNAL:
                                launchRegistrationRequest(info, deviceAlias);
                                break;
                            case EXTERNAL:
                                RegistrationIntentReceiver.launchExternalRegistrationIntent(getContext(), info);
                                break;
                            default:
                                registerError(new Exception("Registration mode not supported: " + registrationMode));
                                break;
                        }
                    } else {
                        Ln.d("Registration info did not change since last registration");
                        notifySuccess(newDeviceAlias);
                    }
                });
            } else {
                Exception setupError = setupValidationFailure;
                registerError(setupError == null
                        ? new Exception("Application ID is not setup in TwinPush SDK; call setup before register")
                        : new Exception("Cannot register because TwinPush setup failed: " + setupError.getMessage(), setupError));
            }
        });
    }

    @Override
    public void unregister() {
        storeRegistration(null, null, null);
    }

    public void onRegistrationSuccess(@NonNull String deviceId, @NonNull RegistrationInfo info) {
        storeRegistration(deviceId, info.getDeviceAlias(), TwinPushPreferences.digest(info.toString()));
        Ln.i("Device successfully registered on TwinPush (deviceId:%s, alias:%s)", deviceId, info.getDeviceAlias());
        notifySuccess(info.getDeviceAlias());
    }

    private void storeRegistration(String deviceId, String alias, String hash) {
        ContentValues values = new ContentValues();
        values.put(PREF_DEVICE_ID, deviceId);
        values.put(PREF_DEVICE_ALIAS, alias);
        values.put(PREF_REGISTRATION_HASH, hash);
        getPreferences().putAll(values);
    }

    private void launchRegistrationRequest(final RegistrationInfo info, final String requestedAlias) {
        if (getApiKey() != null) {
            if (registerRequest != null) {
                registerRequest.cancel();
            }
            registerRequest = getRequestFactory().
                    register(info,
                            new RegisterRequest.Listener() {

                                @Override
                                public void onError(Exception exception) {
                                    registerRequest = null;
                                    registerError(exception);
                                }

                                @Override
                                public void onRegistrationSuccess(String deviceId, String serverAlias) {
                                    registerRequest = null;
                                    if (requestedAlias == null && serverAlias != null) {
                                        info.setDeviceAlias(serverAlias);
                                    }
                                    DefaultTwinPushSDK.this.onRegistrationSuccess(deviceId, info);
                                }
                            });
        } else {
            registerError(new Exception("API Key is not setup in TwinPush SDK"));
        }
    }

    private void notifySuccess(final String deviceAlias) {
        if (registrationListener != null) {
            Handler mainHandler = new Handler(Looper.getMainLooper());
            mainHandler.post(() -> {
                if (registrationListener != null) {
                    registrationListener.onRegistrationSuccess(deviceAlias);
                    registrationListener = null;
                }
            });
        }
    }

    private void registerError(final Exception e) {
        // Sender ID is not setup
        Ln.e(e);
        if (registrationListener != null) {
            Handler mainHandler = new Handler(Looper.getMainLooper());
            mainHandler.post(() -> {
                if (registrationListener != null) {
                    registrationListener.onRegistrationError(e);
                    registrationListener = null;
                }
            });
        }
    }

    @Override
    public void getNotifications(int page, int resultsPerPage, List<String> tags, List<String> noTags, boolean ignoreNonRichNotifications, Listener listener) {
        getRequestFactory().getNotificationInbox(page, resultsPerPage, tags, noTags, ignoreNonRichNotifications, listener);
    }

    @Override
    public void getNotifications(int page, int resultsPerPage, GetNotificationsRequest.Listener listener) {
        getNotifications(page, resultsPerPage, null, null, true, listener);
    }

    @Override
    public void getUserInbox(int page, int resultsPerPage, GetInboxRequest.Listener listener) {
        getRequestFactory().getUserInbox(page, resultsPerPage, null, null, listener);
    }

    @Override
    public void getUserInbox(int page, int resultsPerPage, List<String> tags, List<String> noTags, GetInboxRequest.Listener listener) {
        getRequestFactory().getUserInbox(page, resultsPerPage, tags, noTags, listener);
    }

    @Override
    public void getUserInboxSummary(GetInboxSummaryRequest.Listener listener) {
        getRequestFactory().getUserInboxSummary(listener);
    }

    @Override
    public void getNotification(String notificationId, GetNotificationDetailsRequest.Listener listener) {
        getRequestFactory().getNotification(notificationId, listener);
    }

    @Override
    public void deleteNotification(InboxNotification notification, DefaultListener listener) {
        getRequestFactory().deleteNotification(notification, listener);
    }

    /* Badge count */

    @Override
    public void setBadgeCount(int badgeCount) {
        getRequestFactory().setBadgeCount(badgeCount, getDefaultListener("Set badge count"));
    }

    @Override
    public void getBadgeCount(GetBadgeCountRequest.Listener listener) {
        getRequestFactory().getBadgeCount(listener);
    }

    /* Properties */
    public void setProperty(String name, String value) {
        setProperty(name, value, PropertyType.STRING, null);
    }

    public void setProperty(String name, Boolean value) {
        setProperty(name, value, PropertyType.BOOLEAN, null);
    }

    public void setProperty(String name, Integer value) {
        setProperty(name, value, PropertyType.INTEGER, null);
    }

    public void setProperty(String name, Float value) {
        setProperty(name, value, PropertyType.FLOAT, null);
    }

    public void setProperty(String name, Double value) {
        setProperty(name, value, PropertyType.FLOAT, null);
    }

    public void setEnumProperty(String name, String value) {
        setProperty(name, value, PropertyType.ENUM, null);
    }

    public void setProperty(String name, List<String> value) {
        setProperty(name, value, PropertyType.ENUM_LIST, null);
    }

    public void setProperty(final String name, final Object value, PropertyType type, DefaultListener listener) {
        DefaultListener requestListener = listener != null ? listener : getDefaultListener(String.format("Set property '%s' = '%s'", name, value == null ? "null" : value.toString()));
        if (isDeviceRegistered()) {
            getRequestFactory().setCustomProperty(name, type, value, requestListener);
        } else {
            requestListener.onError(new Exception("Not launching 'Set custom property': Device unregistered"));
        }
    }

    public void clearProperties() {
        this.clearProperties(null);
    }

    public void clearProperties(DefaultListener listener) {
        DefaultListener requestListener = listener != null ? listener : getDefaultListener("Clear properties");
        if (isDeviceRegistered()) {
            getRequestFactory().clearCustomProperties(requestListener);
        } else {
            requestListener.onError(new Exception("Not launching 'Clear custom properties': Device unregistered"));
        }
    }

    /* Location */

    public void setLocation(double latitude, double longitude) {
        Location location = new Location("USER_ENTRY");
        location.setLatitude(latitude);
        location.setLongitude(longitude);
        location.setTime(new Date().getTime());
        setLocation(location);
    }

    public void setLocation(Location location) {
        double latitude = location.getLatitude();
        double longitude = location.getLongitude();
        setLastKnownLocation(location);
        DefaultListener listener = getDefaultListener("Update location");
        if (isDeviceRegistered()) {
            getRequestFactory().reportStatistics(latitude, longitude, listener);
        } else {
            Ln.w("Not launching 'Location update': Device unregistered");
        }
    }

    public void updateLocation() {
        updateLocation(LocationPrecision.MEDIUM);
    }

    public void updateLocation(LocationPrecision precision) {
        Location location = locationFinder.getLastBestLocation(precision.getMinUpdateDistance(), precision.getMinUpdateTime());
        if (location != null) {
            setLocation(location.getLatitude(), location.getLongitude());
        }
    }

    // Background location

    private PendingIntent getBackgroundLocationIntent() {
        Intent passiveIntent = new Intent(getContext(), LocationChangeReceiver.class);
        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ?
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE :
                PendingIntent.FLAG_UPDATE_CURRENT;
        return PendingIntent.getBroadcast(getContext(), 0, passiveIntent, flags);
    }

    public void startMonitoringLocationChanges() {
        startMonitoringLocationChanges(LocationPrecision.MEDIUM);
    }

    public void startMonitoringLocationChanges(LocationPrecision precision) {
        Ln.i("Registering for location updates");
        ContentValues values = new ContentValues();
        values.put(PREF_LOCATION_MIN_UPDATE_TIME, precision.getMinUpdateTime());
        values.put(PREF_LOCATION_MIN_UPDATE_DISTANCE, precision.getMinUpdateDistance());
        getPreferences().putAll(values);
        setMonitoringLocationChanges(true);
        registerForLocationUpdates();
    }

    public void stopMonitoringLocationChanges() {
        setMonitoringLocationChanges(false);
        if (ContextCompat.checkSelfPermission(getContext(), android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(getContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            LocationManager locationManager = (LocationManager) getContext().getSystemService(Context.LOCATION_SERVICE);
            if (locationManager != null) {
                locationManager.removeUpdates(getBackgroundLocationIntent());
            }
        }
    }

    @SuppressLint("MissingPermission")
    public void registerForLocationUpdates() {
        if (ContextCompat.checkSelfPermission(getContext(), android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(getContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            LocationManager locationManager = (LocationManager) getContext().getSystemService(Context.LOCATION_SERVICE);
            if (locationManager != null) {
                locationManager.requestLocationUpdates(
                        LocationManager.PASSIVE_PROVIDER,
                        getLocationMinUpdateTime(),
                        getLocationMinUpdateDistance(),
                        getBackgroundLocationIntent());
            }
        } else {
            Ln.e("Could not start location updates, required permissions not found");
        }
    }

    private void setMonitoringLocationChanges(boolean monitoring) {
        getPreferences().put(PREF_MONITOR_LOCATION_CHANGES, monitoring);
    }

    public boolean isMonitoringLocationChanges() {
        return getPreferences().getBoolean(PREF_MONITOR_LOCATION_CHANGES, false);
    }

    /* Use statistics */

    public void activityStart(Activity activity) {
        PinningRuntime.get(getContext()).refresh();
        if (openedActivities.isEmpty()) {
            onApplicationOpen();
        }
        if (!openedActivities.contains(activity)) {
            openedActivities.add(activity);
        }
    }

    public void activityStop(Activity activity) {
        openedActivities.remove(activity);
        if (openedActivities.isEmpty()) {
            onApplicationClose();
        }
    }

    private void onApplicationOpen() {
        if (isDeviceRegistered()) {
            DefaultListener listener = getDefaultListener("On Application Open");
            getRequestFactory().openApp(listener);
        } else {
            Ln.w("Not launching 'On application open event': Device unregistered");
        }
    }

    private void onApplicationClose() {
        if (isDeviceRegistered()) {
            DefaultListener listener = getDefaultListener("On Application Close");
            getRequestFactory().closeApp(listener);
        } else {
            Ln.w("Not launching 'On application close event': Device unregistered");
        }
    }

    @Override
    public void onNotificationOpen(String notificationId) {
        if (notificationId != null) {
            DefaultListener listener = getDefaultListener(String.format("On Notification Open: %s", notificationId));
            getRequestFactory().openNotification(notificationId, listener);
        }
    }

    @Override
    public void onNotificationOpen(PushNotification notification) {
        if (notification != null) {
            onNotificationOpen(notification.getId());
        }
    }

    @Override
    public void onNotificationReceived(PushNotification notification) {
        if (notification != null) {
            onNotificationReceived(notification.getId());
        }
    }

    @Override
    public void onNotificationReceived(String notificationId) {
        if (notificationId != null) {
            DefaultListener listener = getDefaultListener(String.format("On Notification Received: %s", notificationId));
            getRequestFactory().onReceivedNotification(notificationId, listener);
        }
    }

    /* Storage */
    private TwinPushPreferences preferences;

    private synchronized TwinPushPreferences getPreferences() {
        if (preferences == null) {
            preferences = TwinPushPreferences.open(getContext());
        }
        return preferences;
    }

    /* Getters & Setters */
    public Context getContext() {
        return _context;
    }

    @Override
    public String getDeviceAlias() {
        return getPreferences().getString(PREF_DEVICE_ALIAS, null);
    }

    @Override
    public String getDeviceId() {
        return getPreferences().getString(PREF_DEVICE_ID, null);
    }

    @Override
    public String getApiKey() {
        return getPreferences().getString(PREF_TWINPUSH_API_KEY, null);
    }

    public String getAppId() {
        return getPreferences().getString(PREF_TWINPUSH_APP_ID, null);
    }

    public long getLocationMinUpdateTime() {
        return getPreferences().getLong(PREF_LOCATION_MIN_UPDATE_TIME, 0);
    }

    public int getLocationMinUpdateDistance() {
        return getPreferences().getInt(PREF_LOCATION_MIN_UPDATE_DISTANCE, 0);
    }

    @Override
    public void setDeviceUDID(String deviceUDID) {
        getPreferences().put(PREF_DEVICE_UDID, deviceUDID);
    }

    @SuppressLint("HardwareIds")
    private String getDeviceUDID() {
        return getPreferences().getString(PREF_DEVICE_UDID, Secure.getString(getContext().getContentResolver(), Secure.ANDROID_ID));
    }

    private SetupCompletion setupCompletion;

    @Override
    public synchronized boolean setup(TwinPushOptions options) {
        return setup(options, null);
    }

    @Override
    public synchronized boolean setup(TwinPushOptions options, SetupListener listener) {
        PinningController controller = PinningRuntime.get(getContext());
        final long generation;
        try {
            if (options == null) throw new IllegalArgumentException("options object is null");
            if (!Strings.notEmpty(options.twinPushAppId)) throw new IllegalArgumentException("App ID is required");
            if (options.registrationMode == null) throw new IllegalArgumentException("registration mode is required");
            if (options.preferredPlatform == null) throw new IllegalArgumentException("preferred platform is required");
            if (options.preferredPlatform == null) throw new IllegalArgumentException("preferred platform is required");
            if (!Strings.notEmpty(options.twinPushApiKey) && options.registrationMode == RegistrationMode.INTERNAL)
                throw new IllegalArgumentException("API Key is required for Internal registration mode");
            if (!Strings.notEmpty(options.subdomain) && !Strings.notEmpty(options.serverHost))
                throw new IllegalArgumentException("subdomain or serverHost is required");
            String origin = options.serverHost != null ? options.serverHost : String.format(DEFAULT_HOST, options.subdomain);
            generation = controller.configure(options.certificatePinningKey, origin,
                    options.twinPushAppId, options.twinPushApiKey, () -> storeOptions(options));
        } catch (IllegalArgumentException | IllegalStateException | SQLiteException error) {
            setupValidationFailure = error;
            Ln.e("TwinPush Setup Error: %s", error.getMessage());
            if (listener != null) new Handler(Looper.getMainLooper()).post(() -> listener.onError(error));
            return false;
        }
        setupValidationFailure = null;
        if (setupCompletion != null) setupCompletion.cancel();
        setupCompletion = null;
        createNotificationChannel();
        if (listener != null) {
            setupCompletion = new SetupCompletion(controller, generation, listener);
            setupCompletion.start();
        }
        return true;
    }

    private void storeOptions(TwinPushOptions options) {
        ContentValues values = new ContentValues();
        String previousApp = getAppId();
        if (Strings.notEmpty(previousApp) && !Strings.equals(options.twinPushAppId, previousApp)) {
            values.putNull(PREF_DEVICE_ID);
            values.putNull(PREF_DEVICE_ALIAS);
            values.putNull(PREF_REGISTRATION_HASH);
        }
        values.put(PREF_TWINPUSH_APP_ID, options.twinPushAppId);
        values.put(PREF_TWINPUSH_API_KEY, options.twinPushApiKey);
        values.put(PREF_REGISTRATION_MODE, options.registrationMode.getId());
        values.put(PREF_PUSH_ACK_ENABLED, options.pushAckEnabled ? Boolean.TRUE : null);
        values.put(PREF_PREFERRED_PLATFORM, options.preferredPlatform.toString());
        values.put(PREF_SILENT_RECEIVER, options.silentPushReceiverClass == null
                ? null : options.silentPushReceiverClass.getCanonicalName());
        values.put(PREF_TWINPUSH_CUSTOM_HOST, options.serverHost);
        if (options.serverHost == null) values.put(PREF_TWINPUSH_SUBDOMAIN, options.subdomain);
        getPreferences().putAll(values);
    }

    @Override
    @Deprecated
    public synchronized void enableCertificatePinning(String key) {
        PinningRuntime.get(getContext()).enable(key, getServerHost(), getAppId(), getApiKey());
        if (setupCompletion != null) setupCompletion.cancel();
        setupCompletion = null;
    }

    public void createNotificationChannel() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            NotificationChannel channel =
                    new NotificationChannel(
                            getContext().getString(R.string.twinPush_default_channel_id),
                            getContext().getString(R.string.twinPush_default_channel_name),
                            getContext().getResources().getInteger(R.integer.twinPush_default_channel_importance));
            NotificationManager manager = (NotificationManager) getContext().getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private TwinPushRequestFactory getRequestFactory() {
        return TwinPushRequestFactory.getSharedinstance(getContext());
    }

    private DefaultListener getDefaultListener(final String requestName) {
        return new DefaultListener() {

            @Override
            public void onError(Exception exception) {
                Ln.e(exception, String.format("Error while trying to send %s request", requestName));
            }

            @Override
            public void onSuccess() {
                Ln.i("Successfuly sent %s request", requestName);
            }
        };
    }

    private void setLastKnownLocation(Location location) {
        if (location != null) {
            ContentValues values = new ContentValues();
            values.put(PREF_LOCATION_LATITUDE, (float) location.getLatitude());
            values.put(PREF_LOCATION_LONGITUDE, (float) location.getLongitude());
            values.put(PREF_LOCATION_ALTITUDE, (float) location.getAltitude());
            values.put(PREF_LOCATION_ACCURACY, location.getAccuracy());
            values.put(PREF_LOCATION_TIME, location.getTime());
            values.put(PREF_LOCATION_PROVIDER, location.getProvider());
            getPreferences().putAll(values);
        }
    }

    @Override
    public Location getLastKnownLocation() {
        Location location = null;
        TwinPushPreferences pref = getPreferences();
        long time = pref.getLong(PREF_LOCATION_TIME, 0);
        if (time > 0) {
            float latitude = pref.getFloat(PREF_LOCATION_LATITUDE, 0);
            float longitude = pref.getFloat(PREF_LOCATION_LONGITUDE, 0);
            float altitude = pref.getFloat(PREF_LOCATION_ALTITUDE, 0);
            float accuracy = pref.getFloat(PREF_LOCATION_ACCURACY, 0);
            String provider = pref.getString(PREF_LOCATION_PROVIDER, "");
            location = new Location(provider);
            location.setAccuracy(accuracy);
            location.setLatitude(latitude);
            location.setLongitude(longitude);
            location.setAltitude(altitude);
            location.setTime(time);
        }
        return location;
    }

    @Override
    public void onLocationChanged(Location location) {
        setLocation(location.getLatitude(), location.getLongitude());
    }

    @Override
    public void onProviderDisabled(String provider) {
    }

    @Override
    public void onProviderEnabled(String provider) {
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public boolean isDeviceRegistered() {
        return getDeviceId() != null;
    }

    public String getSubdomain() {
        return getPreferences().getString(PREF_TWINPUSH_SUBDOMAIN, DEFAULT_SUBDOMAIN);
    }

    public String getServerHost() {
        return getPreferences().getString(PREF_TWINPUSH_CUSTOM_HOST, String.format(DEFAULT_HOST, getSubdomain()));
    }

    private String getRegistrationHash() {
        return getPreferences().getString(PREF_REGISTRATION_HASH, null);
    }

    private RegistrationMode getRegistrationMode() {
        return RegistrationMode.fromId(getPreferences().
                getInt(PREF_REGISTRATION_MODE, RegistrationMode.INTERNAL.getId())
        );
    }

    @NonNull
    private Platform getPreferredPlatform() {
        try {
            return Platform.valueOf(
                    getPreferences().getString(PREF_PREFERRED_PLATFORM,
                            Platform.ANDROID.toString()));
        } catch (Exception exception) {
            return Platform.ANDROID;
        }
    }

    @Override
    public boolean isPushAckEnabled() {
        return getPreferences().getBoolean(PREF_PUSH_ACK_ENABLED, false);
    }

    public Class<? extends SilentPushReceiver> getSilentReceiverClass() {
        String className = getPreferences().getString(PREF_SILENT_RECEIVER, null);
        if (className != null) {
            try {
                return Class.forName(className).asSubclass(SilentPushReceiver.class);
            } catch (ClassNotFoundException e) {
                Ln.e(e, "Error trying to obtain notification receiver class");
            }
        }
        return null;
    }

    public SilentPushReceiver getSilentReceiver() {
        Class<? extends SilentPushReceiver> receiverClass = getSilentReceiverClass();
        if (receiverClass != null) {
            try {
                return receiverClass.newInstance();
            } catch (Exception ex) {
                Ln.e(ex, "Error trying to obtain notification receiver class");
            }
        }
        return null;
    }

    /* Customizable Firebase instance */
    private FirebaseApp firebase = null;
    private final static String FIREBASE_NAME = "twinpush";

    @Override
    public FirebaseApp getFirebaseApp() {
        if (firebase == null) {
            String firebaseAppId = getContext().getString(R.string.fcmMobileAppId);
            if (Strings.notEmpty(firebaseAppId)) {
                // Manually configure Firebase Options
                FirebaseOptions options = new FirebaseOptions.Builder()
                        .setApplicationId(firebaseAppId)
                        .setProjectId(getContext().getString(R.string.fcmProjectId))
                        .setApiKey(getContext().getString(R.string.fcmApiKey))
                        .setGcmSenderId(getContext().getString(R.string.fcmProjectNumber))
                        .build();

                // Initialize with TwinPush app name
                if (!isDefaultFirebaseInitialized()) {
                    Ln.i("Using customized Firebase App as PRIMARY with ID %s", firebaseAppId);
                    FirebaseApp.initializeApp(getContext(), options);
                    // Retrieve TwinPush firebase app.
                    firebase = FirebaseApp.getInstance();
                } else {
                    Ln.i("Using customized Firebase App as SECONDARY with ID %s", firebaseAppId);
                    FirebaseApp.initializeApp(getContext(), options, FIREBASE_NAME);
                    // Retrieve TwinPush firebase app.
                    firebase = FirebaseApp.getInstance(FIREBASE_NAME);
                }

            } else {
                firebase = FirebaseApp.getInstance();
                Ln.i("Using DEFAULT Firebase App");
            }
        }
        return firebase;
    }

    private final static String FIREBASE_DEFAULT_APP_NAME = "[DEFAULT]";

    private boolean isDefaultFirebaseInitialized() {
        boolean hasBeenInitialized = false;
        List<FirebaseApp> firebaseApps = FirebaseApp.getApps(getContext());
        for (FirebaseApp app : firebaseApps) {
            if (app.getName().equals(FIREBASE_DEFAULT_APP_NAME)) {
                hasBeenInitialized = true;
            }
        }
        return hasBeenInitialized;
    }

    @Override
    public void getFirebaseToken(@NonNull GetTokenListener listener) {
        Ln.d("Requesting FCM Token...");
        // Initialize Firebase App first
        getFirebaseApp();
        FirebaseMessaging.getInstance().getToken()
                .addOnCompleteListener(task -> {
                    if (!task.isSuccessful()) {
                        Ln.w("Fetching FCM registration token failed", task.getException());
                        return;
                    }

                    // Get new FCM registration token
                    String token = task.getResult();

                    // Log and toast
                    Ln.d("FCM Token fetched: %s", token);
                    listener.onTokenSuccess(token);
                });
    }

    @Nullable
    private String getHMSToken() {
        return HmsStatus.getHMSToken(getContext());
    }

    private void getPlatformAndToken(@NonNull GetTokenAndPlatformListener listener) {
        List<Platform> availablePlatforms = new ArrayList<>();
        if (isGoogleServicesAvailable()) availablePlatforms.add(Platform.ANDROID);
        if (isHuaweiServicesAvailable()) availablePlatforms.add(Platform.HUAWEI);
        final Platform preferredPlatform = getPreferredPlatform();
        final Platform selectedPlatform;
        final String pushToken;
        if (availablePlatforms.isEmpty()) {
            selectedPlatform = preferredPlatform;
            pushToken = null;
        } else {
            if (availablePlatforms.contains(getPreferredPlatform())) {
                selectedPlatform = getPreferredPlatform();
            } else {
                selectedPlatform = availablePlatforms.get(0);
            }
            switch (selectedPlatform) {
                case HUAWEI: pushToken = getHMSToken(); break;
                case ANDROID:
                default: {
                    getFirebaseToken(new GetTokenListener() {
                        @Override
                        public void onTokenError(Exception exception) {
                            Ln.e(exception, "Error trying to obtain push token");
                            listener.onResult(selectedPlatform, null);
                        }

                        @Override
                        public void onTokenSuccess(String token) {
                            listener.onResult(selectedPlatform, token);
                        }
                    });
                    return;
                }
            }
        }
        listener.onResult(selectedPlatform, pushToken);
    }

    private boolean isGoogleServicesAvailable() {
        return GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(getContext()) ==
                com.google.android.gms.common.ConnectionResult.SUCCESS;
    }

    private boolean isHuaweiServicesAvailable() {
        return HmsStatus.isHuaweiServicesAvailable(getContext());
    }
}
