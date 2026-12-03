package com.magmaguy.betterstructures.config.contentpackages.premade;

import com.magmaguy.betterstructures.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

/**
 * Dali's premium Winter Holidays pack (2026-12-03). Until Nightbreak publishes the slug, the setup menu lists it
 * under Coming soon (NightbreakContentManager.isKnownUnpublished), so it needs no coming-soon mark.
 */
public class WinterHolidaysPremium extends ContentPackageConfigFields {
    public WinterHolidaysPremium() {
        super("betterstructures_winterpack_premium",
                true,
                "&bWinter Holidays Premium",
                List.of("&fA pack of 13 winter holiday builds!"),
                "https://nightbreak.io/content/winter-holidays-premium/",
                "bs_winterpack_premium");
        setContentPackageType(ContentPackageType.STRUCTURE);
        setNightbreakSlug("winter-holidays-premium");
    }
}
