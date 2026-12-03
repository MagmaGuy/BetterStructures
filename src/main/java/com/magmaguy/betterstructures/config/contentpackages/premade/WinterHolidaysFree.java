package com.magmaguy.betterstructures.config.contentpackages.premade;

import com.magmaguy.betterstructures.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

/**
 * Dali's free Winter Holidays pack (2026-12-03). Until Nightbreak publishes the slug, the setup menu lists it
 * under Coming soon (NightbreakContentManager.isKnownUnpublished), so it needs no coming-soon mark.
 */
public class WinterHolidaysFree extends ContentPackageConfigFields {
    public WinterHolidaysFree() {
        super("betterstructures_winterpack_free",
                true,
                "&bWinter Holidays Free",
                List.of("&fA pack of 7 winter holiday builds!"),
                "https://nightbreak.io/content/winter-holidays-free/",
                "bs_winterpack_free");
        setContentPackageType(ContentPackageType.STRUCTURE);
        setNightbreakSlug("winter-holidays-free");
    }
}
