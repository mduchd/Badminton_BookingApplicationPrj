package com.badmintonbooking.admin.dto;

import com.badmintonbooking.admin.entity.AloBookingFacilityProfile;

public record AloBookingFacilityProfileDto(
        Long facilityId,
        String alobookingCode,
        Integer publishedCourtCount,
        String publicContact,
        String bookingUrl,
        String bookingSourceUrl
) {
    public static AloBookingFacilityProfileDto from(AloBookingFacilityProfile profile) {
        return new AloBookingFacilityProfileDto(
                profile.getFacilityId(),
                profile.getAlobookingCode(),
                profile.getPublishedCourtCount(),
                profile.getPublicContact(),
                profile.getBookingUrl(),
                profile.getBookingSourceUrl());
    }
}
