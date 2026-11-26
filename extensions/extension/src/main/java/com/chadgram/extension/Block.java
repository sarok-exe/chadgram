package com.chadgram.extension;

import android.util.Log;

import java.io.IOException;
import java.net.URI;

/**
 * Network content blocking, invoked from Instagram's TigonServiceLayer just
 * after each request URI is materialised. Throwing an IOException there makes
 * Instagram treat the request as a network failure and the surface stays empty.
 *
 * Toggleable blocks are gated on {@link Config}; analytics and commerce
 * endpoints are always blocked.
 */
public final class Block {

    private Block() {}

    /** Account/user recommendation surfaces ("Suggested for you", chaining, ...). */
    private static final String[] SUGGESTED = {
            "/discover/ayml/",
            "/discover/sectioned_ayml/",
            "/discover/chaining/",
            "/discover/recommended_accounts_for_category/",
            "/discover/suggested_businesses/",
            "/discover/recs_from_friends_suggestions/",
            "/discover/recs_from_friends_user_info/",
            "/discover/surface_with_su/",
            "/discover/fetch_suggestion_details/",
            "/discover/account_discovery/",
            "/discover/reshare_suggestions/",
            "/fbsearch/accounts_recs/",
            "/friendships/feed_favorites_suggestions/",
            "/friendships/share_to_friends_story_suggested_users/",
            "/direct_v2/search_friending_suggestions/",
            "/business/discovery/suggest_business/",
    };

    /**
     * Feed-item JSON type tokens for ad/promo units injected inline into the
     * timeline payload. Gated on the Ads toggle. {@code media_or_ad} (regular
     * posts) is deliberately absent — dropping it would empty the whole feed.
     */
    private static final String[] AD_FEED_UNITS = {
            "ad4ad",
            "intent_aware_ad_pivot",
            "stand_alone_multi_ad_pivot",
    };

    /**
     * Feed-item JSON type tokens for suggested / "netego" units injected inline
     * into the timeline payload. Gated on the Suggested toggle.
     */
    private static final String[] SUGGESTED_FEED_UNITS = {
            "clips_netego",
            "stories_netego",
            "bloks_netego",
            "in_feed_survey",
            "suggested_users",
            "suggested_top_accounts",
            "suggested_igd_channels",
    };

    /**
     * Garbage type token returned for a blocked unit. It matches no real case in
     * Instagram's feed-item parser, so the unit falls through to the parser's
     * "unknown FeedItem type" branch and is dropped without a crash.
     */
    private static final String INVALID_FEED_TYPE = "chadgram_blocked";

    /** Ad-delivery surfaces injected into feed, stories, profile, DMs, explore, commerce. */
    private static final String[] ADS = {
            "/api/v1/ads/",
            "/feed/async_ads_ranking/",
            "/feed/contextual_multi_ads/",
            "/feed/shop_everything_feed_of_ads",
            "/feed/user_interests_contextual_feed_of_ads/",
            "/clips/ads_discover_sync_flow/",
            "/discover/chaining_experience_contextual_ads/",
            "/discover/chaining_experience_notification_ads/",
            "/direct_v2/ads_for_ctd_ads_thread_view/",
            "/direct_v2/should_show_ad_responses_tab/",
            "/profile_ads/get_profile_ads/",
            "/stories/stories_high_intent_discovery_ads/",
            "/stories/stories_intent_aware_ads/",
            "/commerce/product_collections/ads_collection_page/",
    };

    /** Main hook: throw if this request should be blocked. */
    public static void throwIfBlocked(URI uri) throws IOException {
        if (uri == null) return;
        String path = uri.getPath();
        if (path == null) return;

        // Debug builds only (see DebugBridge): logs every path Instagram asks for,
        // which is how a surface that started arriving over a new endpoint gets
        // found. Always false in a release build.
        if (DebugBridge.isNetworkTraceEnabled()) Log.i("FeurNet", path);

        // --- Toggleable content blocks ---
        if (Config.isFeedBlocked() && path.contains("/feed/timeline/")) throw blocked();
        if (Config.isStoriesBlocked() && path.contains("/feed/reels_tray")) throw blocked();
        if (Config.isExploreBlocked() && path.contains("/discover/topical_explore")) throw blocked();
        boolean clipsPath = path.contains("/clips/home/")
                || path.contains("/clips/discover")
                || path.contains("/clips/get_blend_medias/");
        if (Config.isReelsBlocked() && clipsPath) throw blocked();
        // Spend the daily reel budget before fetching another page: once the cap
        // is reached, new reels simply do not arrive on any surface that pages
        // through the clips endpoints.
        if (Config.isReelsLimited() && clipsPath && ReelsLimit.isLimitReached()) throw blocked();
        if (Config.isSuggestedBlocked() && containsAny(path, SUGGESTED)) throw blocked();
        if (Config.isAdsBlocked() && containsAny(path, ADS)) throw blocked();

        // --- Always-blocked analytics / commerce ---
        // No trailing slash: the family has a "_www" sibling
        // (/feed/injected_reels_media_www/) that a slash-terminated match misses.
        if (path.contains("/feed/injected_reels_media")
                || path.contains("/logging/")
                || path.contains("/async_ads_privacy/")
                || path.contains("/async_critical_notices/")
                || isMediaSeen(path)
                || path.contains("/api/v1/fbupload/")
                || path.contains("/api/v1/stats/")
                || path.contains("/api/v1/commerce/")
                || path.contains("/api/v1/shopping/")
                || path.contains("/api/v1/sellable_items/")) {
            throw blocked();
        }
    }

    /**
     * Feed-item parse hook: invoked from Instagram's feed-item deserialiser with
     * each item's JSON type token. Returns an invalid token when that unit should
     * be hidden (so the parser skips it), or the token unchanged otherwise.
     */
    public static String replaceFeedItemType(String key) {
        if (key == null) return null;
        // A new unit starts: whatever media it wraps is parsed right after this.
        MEDIA_IS_AD.get()[0] = false;
        MEDIA_IS_REEL.get()[0] = false;
        LAST_MEDIA.set(null);
        boolean drop = (Config.isAdsBlocked() && equalsAny(key, AD_FEED_UNITS))
                || (Config.isSuggestedBlocked() && equalsAny(key, SUGGESTED_FEED_UNITS));
        // Debug builds only (see DebugBridge): shows every unit type the timeline
        // actually contains and whether it was dropped — the way to tell a patch
        // that no longer runs from one whose unit list is out of date.
        if (DebugBridge.isNetworkTraceEnabled()) {
            Log.i("FeurFeed", (drop ? "drop " : "keep ") + key);
        }
        return drop ? INVALID_FEED_TYPE : key;
    }

    /**
     * JSON fields only a sponsored media carries. A sponsored post reaches the
     * timeline in the same {@code media_or_ad} unit as an organic one, so the
     * unit type cannot tell them apart; these fields can. {@code injected} holds
     * the "Sponsored" label and is on every ad, including the "ad break" ones;
     * {@code dr_ad_type} (direct-response ads) backs it up should it be renamed.
     * Organic posts carry other ad-sounding fields ({@code should_request_ads},
     * {@code is_paid_partnership}), which is why the list is this narrow.
     */
    private static final String[] AD_MEDIA_FIELDS = {
            "injected",
            "dr_ad_type",
    };

    /**
     * Whether the media being parsed on this thread is sponsored. Reset by
     * {@link #replaceFeedItemType} as each feed unit starts, set by
     * {@link #onMediaField}, read by {@link #filterFeedMedia} once the unit's
     * media is built. Parsing is synchronous on one thread, so a ThreadLocal
     * keeps concurrent feed and non-feed parses apart.
     */
    private static final ThreadLocal<boolean[]> MEDIA_IS_AD = new ThreadLocal<boolean[]>() {
        @Override protected boolean[] initialValue() { return new boolean[1]; }
    };

    /**
     * JSON field only a reel's media carries. {@code Media.A36()} reads exactly
     * this key to expose its clips metadata, so its presence identifies a reel on
     * every surface — the feed, Explore, the Reels tab and Direct shares.
     */
    private static final String[] REEL_MEDIA_FIELDS = {
            "clips_metadata",
    };

    /** Whether the media being parsed on this thread is a reel; see {@link #MEDIA_IS_AD}. */
    private static final ThreadLocal<boolean[]> MEDIA_IS_REEL = new ThreadLocal<boolean[]>() {
        @Override protected boolean[] initialValue() { return new boolean[1]; }
    };

    /**
     * The last Media handed back by the deserialiser (unwrapped from the parse
     * result) and whether it exceeded the daily reel cap. {@link #filterFeedMedia}
     * runs right after that same object is returned, so it can drop it without
     * re-deriving anything.
     */
    private static final ThreadLocal<Object> LAST_MEDIA = new ThreadLocal<>();
    private static final ThreadLocal<boolean[]> LAST_MEDIA_OVER = new ThreadLocal<boolean[]>() {
        @Override protected boolean[] initialValue() { return new boolean[1]; }
    };

    /**
     * Media parse hook: called with every JSON field name of every media Instagram
     * parses, carousel children included (a child of an ad is an ad too).
     */
    public static void onMediaField(String key) {
        if (key == null) return;
        if (equalsAny(key, AD_MEDIA_FIELDS)) MEDIA_IS_AD.get()[0] = true;
        if (equalsAny(key, REEL_MEDIA_FIELDS)) MEDIA_IS_REEL.get()[0] = true;
    }

    /**
     * Media parse hook: called once with the finished object at every return of
     * Instagram's media deserialiser. Counts reels against the daily budget and
     * remembers whether this one is past the cap, for {@link #filterFeedMedia}.
     */
    public static void onMediaParsed(Object media) {
        boolean reel = MEDIA_IS_REEL.get()[0];
        MEDIA_IS_REEL.get()[0] = false;
        if (!reel || media == null) {
            LAST_MEDIA.set(null);
            LAST_MEDIA_OVER.get()[0] = false;
            return;
        }

        // The deserialiser returns a wrapper (Media + flag); remember the Media
        // itself so filterFeedMedia can recognise the same object right after.
        Object reelMedia = ReelsLimit.mediaOfParsed(media);
        boolean over = Config.isReelsLimited() && ReelsLimit.onReel(media);
        LAST_MEDIA.set(reelMedia);
        LAST_MEDIA_OVER.get()[0] = over;
        // Debug builds only (see DebugBridge): shows the counter move and the
        // exact reel that tipped it over.
        if (DebugBridge.isNetworkTraceEnabled()) {
            Log.i("FeurReels", (over ? "over limit " : "counted ")
                    + ReelsLimit.seenToday() + "/" + ReelsLimit.LIMIT);
        }
    }

    /**
     * Feed-unit hook: called with the media a feed unit wraps, once parsed.
     * Returns null for a sponsored one when ads are blocked, or for a reel past
     * the daily cap, which leaves the unit empty — the same state as an unknown
     * unit type, which Instagram drops.
     */
    public static Object filterFeedMedia(Object media) {
        boolean sponsored = media != null && MEDIA_IS_AD.get()[0] && Config.isAdsBlocked();
        boolean overLimit = media != null
                && media == LAST_MEDIA.get()
                && LAST_MEDIA_OVER.get()[0];
        boolean drop = sponsored || overLimit;
        if (DebugBridge.isNetworkTraceEnabled()) {
            Log.i("FeurFeed", (drop ? "drop " : "keep ")
                    + (overLimit ? "reel over daily limit"
                    : MEDIA_IS_AD.get()[0] ? "sponsored media" : "media"));
        }
        return drop ? null : media;
    }

    private static boolean equalsAny(String value, String[] options) {
        for (String option : options) {
            if (option.equals(value)) return true;
        }
        return false;
    }

    private static boolean isMediaSeen(String path) {
        return path.contains("/api/v1/media/") && path.contains("/seen");
    }

    private static boolean containsAny(String path, String[] needles) {
        for (String needle : needles) {
            if (path.contains(needle)) return true;
        }
        return false;
    }

    private static IOException blocked() {
        return new IOException("Blocked by Feurstagram");
    }
}
