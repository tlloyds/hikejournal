import XCTest
@testable import HikeJournal
import HikeJournalDomain

final class APIModelsTests: XCTestCase {
    func testRouteOverlapDecodesMeasuredSectionsAndNearbyEvidence() throws {
        let overlap = try JSONDecoder.hikeJournal.decode(
            RouteOverlap.self,
            from: Data(
                #"""
                {"method_version":"route-overlap-v1","corridor_meters":20,"reliable":true,"status":"complete","headline_percent":66.7,"route_a":{"length_meters":1609.3,"matched_meters":965.6,"unclear_meters":0,"percent":60},"route_b":{"length_meters":1609.3,"matched_meters":1207,"unclear_meters":0,"percent":75},"segments":[{"id":"a:0","route":"a","state":"shared","distance_meters":804.6,"coordinates":[{"lat":28,"lng":-82},{"lat":28.01,"lng":-82}],"nearby_photos":[{"id":"photo-1","url":"https://example.test/thumb.jpg","species_names":["Example plant"],"distance_meters":8.2}]}],"guidance":"Directional lengths."}
                """#.utf8
            )
        )

        XCTAssertEqual(overlap.segments.first?.id, "a:0")
        XCTAssertEqual(try XCTUnwrap(overlap.segments.first).distanceMeters, 804.6, accuracy: 0.001)
        XCTAssertEqual(overlap.segments.first?.nearbyPhotos.first?.speciesNames, ["Example plant"])
    }

    func testBotanicalAtlasAndPersonalCoverageDecodePrivateSummaryEvidence() throws {
        let atlas = try JSONDecoder.hikeJournal.decode(
            BotanicalAtlasSnapshot.self,
            from: Data(
                #"""
                {"filters":{"year":2026,"month":4,"taxon_id":42,"phenophase":"flowering","ecology_status":"native"},"grid_meters":100,"total_cell_count":1,"assigned_photo_observations":2,"uncertain_photo_observations":1,"unlocated_photo_observations":1,"route_coverage_complete":true,"guidance":"No record means unknown.","cells":[{"cell_id":"grid:1","grid_x":10,"grid_y":20,"center_lat":28.123,"center_lng":-82.234,"species_count":1,"visit_count":2,"everyday_count":0,"uncertain_count":1,"route_meters":150,"species":[{"species_key":"taxon:42","taxon_id":42,"common_name":"Sundew","scientific_name":"Drosera example","visit_count":2,"months":[4],"phenophases":["flowering"],"ecology_label":"native","ecology_region_code":"US-FL","ecology_place_name":"Florida","ecology_source":"iNaturalist","ecology_source_url":"https://www.inaturalist.org/taxa/42","photos":[{"id":"photo-1","url":"https://example.test/thumb.jpg","caption":"Flower"}],"uncertain_photos":[]}],"cooccurrences":[]}],"unlocated_evidence":[{"species_key":"taxon:42","common_name":"Sundew","date":"2026-04-01","place_name":"Marsh","photo":{"id":"photo-u","url":"https://example.test/u.jpg"}}]}
                """#.utf8
            )
        )
        let coverage = try JSONDecoder.hikeJournal.decode(
            PersonalCoverage.self,
            from: Data(
                #"""
                {"hike_id":"hike-1","status":"complete","reliable":true,"new_ground_miles":1.4,"current_traveled_miles":3,"unique_recorded_miles_nearby":5,"traveled_miles_nearby":8,"nearby_prior_route_count":2,"mapped_trail_gap_available":false,"guidance":"Personal coverage only.","segments":[{"id":"coverage:0","state":"new_this_outing","distance_meters":2253.1,"coordinates":[{"lat":28,"lng":-82},{"lat":28.01,"lng":-82}]}]}
                """#.utf8
            )
        )

        XCTAssertEqual(atlas.cells.first?.species.first?.commonName, "Sundew")
        XCTAssertEqual(atlas.ecologyStatus, "native")
        XCTAssertEqual(atlas.cells.first?.species.first?.ecologyRegionCode, "US-FL")
        XCTAssertEqual(atlas.cells.first?.species.first?.ecologySourceURL, "https://www.inaturalist.org/taxa/42")
        XCTAssertEqual(atlas.unlocatedEvidence.first?.photo?.id, "photo-u")
        XCTAssertEqual(coverage.newGroundMiles, 1.4, accuracy: 0.001)
        XCTAssertFalse(coverage.mappedTrailGapAvailable)
    }

    func testSecondLookSnapshotRetainsCandidateRevisionAndQuestionEvidence() throws {
        let snapshot = try JSONDecoder.hikeJournal.decode(
            SecondLookSnapshot.self,
            from: Data(
                #"""
                {
                  "candidates": [{
                    "id": "candidate-1", "former_taxon_id": 42, "former_name": "Old ID",
                    "former_rank": "species", "match_reason": "same_confirmed_taxon",
                    "related_revision": "2026-12-01T12:00:00Z",
                    "changed": {"id":"obs-1","photo_id":"photo-1","common_name":"New ID","scientific_name":"New species","rank":"species","status":"confirmed","updated_at":"2026-12-01T12:00:00Z","photo":{"id":"photo-1","url":"https://example.test/a.jpg","thumbnail_url":"https://example.test/a-thumb.jpg","caption":"Changed photo"}},
                    "related": {"id":"obs-2","photo_id":"photo-2","common_name":"Old ID","scientific_name":"Old species","rank":"species","status":"confirmed","updated_at":"2026-12-02T12:00:00Z","photo":{"id":"photo-2","url":"https://example.test/b.jpg","thumbnail_url":"https://example.test/b-thumb.jpg","caption":"Related photo"}}
                  }],
                  "questions": [{"id":"question-1","question":"Check the leaf underside","status":"open","tentative_name":"Orchid","evidence":"Leaf shape","anchor_photo":{"id":"photo-3","url":"https://example.test/c.jpg","thumbnail_url":"https://example.test/c-thumb.jpg","caption":"Underside"},"photos":[]}]
                }
                """#.utf8
            )
        )

        XCTAssertEqual(snapshot.candidates.first?.relatedRevision, "2026-12-01T12:00:00Z")
        XCTAssertEqual(snapshot.candidates.first?.related.photo?.url, "https://example.test/b.jpg")
        XCTAssertEqual(snapshot.questions.first?.question, "Check the leaf underside")
        XCTAssertEqual(snapshot.questions.first?.anchorPhoto?.id, "photo-3")
    }

    func testBlindSpotSnapshotKeepsExplainablePhotoViewEvidence() throws {
        let snapshot = try JSONDecoder.hikeJournal.decode(
            BlindSpotsSnapshot.self,
            from: Data(
                #"""
                {"guidance":"No record means unknown.","suggestions":[{"subject_key":"taxon:42:one_visit","gap_type":"one_visit","title":"Only one outing","reason":"One visit","next_action":"Look again","photo_count":20,"visit_count":1,"photos":[{"id":"photo-1","url":"https://example.test/a.jpg","thumbnail_url":"https://example.test/a-thumb.jpg","checked":true,"view_tags":["leaf"]}]}]}
                """#.utf8
            )
        )

        XCTAssertEqual(snapshot.suggestions.first?.subjectKey, "taxon:42:one_visit")
        XCTAssertEqual(snapshot.suggestions.first?.photoCount, 20)
        XCTAssertEqual(snapshot.suggestions.first?.visitCount, 1)
        XCTAssertEqual(snapshot.suggestions.first?.photos.first?.viewTags, ["leaf"])
    }

    func testTrailMedalHistoryKeepsHistoricalUnlockWhenCurrentProgressFalls() throws {
        let snapshot = try JSONDecoder.hikeJournal.decode(
            TrailMedalHistorySnapshot.self,
            from: Data(
                #"""
                {"medals":[
                  {"badge_id":"distance_10","title":"Ten miles","requirement":"Walk ten miles","eligible_now":false,
                   "first_unlock":{"earned_at":"2026-10-03T15:00:00Z","date_precision":"exact","evidence_type":"route","source_hike_id":"hike-4"}},
                  {"badge_id":"species_10","title":"Ten species","requirement":"Find ten species","eligible_now":true,"first_unlock":null}
                ],"guidance":"Historical dates are retained."}
                """#.utf8
            )
        )

        XCTAssertEqual(snapshot.medals.count, 2)
        XCTAssertFalse(snapshot.medals[0].eligibleNow)
        XCTAssertEqual(snapshot.medals[0].firstUnlock?.datePrecision, "exact")
        XCTAssertEqual(snapshot.medals[0].firstUnlock?.sourceHikeID, "hike-4")
        XCTAssertTrue(snapshot.medals[1].eligibleNow)
        XCTAssertNil(snapshot.medals[1].firstUnlock)
    }

    func testYearbookDecodesCountsEvidenceAndHiddenEditorialPhotos() throws {
        let snapshot = try JSONDecoder.hikeJournal.decode(
            YearbookSnapshot.self,
            from: Data(
                #"""
                {
                  "period":{"type":"month","start":"2026-11-01","end_exclusive":"2026-12-01","label":"November 2026","time_zone":"America/New_York","is_complete":true},
                  "summary":{"outing_count":2,"miles":5.4,"active_seconds":7200,"place_count":1,"species_count":3,"photo_count":4,"everyday_species_count":1,"undated_confirmed_count":2,"places":[{"name":"Oak Flat","outing_count":2}]},
                  "outings":[{"id":"hike-1","title":"Boardwalk","hike_date":"2026-11-04","distance_miles":2.2,"duration_seconds":3600,"location_name":"Oak Flat","is_archived":true}],
                  "cover":{"photo_id":"photo-1","note":"A rainy walk.","photo":{"photo_id":"photo-1","date":"2026-11-04","common_name":"Pink sundew","scientific_name":"Drosera capillaris","caption":"Flowers","url":"https://example.test/cover.jpg"}},
                  "hidden_photo_ids":["photo-2"],
                  "photos":[{"photo_id":"photo-1","date":"2026-11-04","common_name":"Pink sundew","scientific_name":"Drosera capillaris","caption":"Flowers","url":"https://example.test/cover.jpg"}],
                  "hidden_photos":[{"photo_id":"photo-2","date":"2026-11-05","common_name":"Orchid","scientific_name":"Orchidaceae example","caption":"","url":"https://example.test/orchid.jpg"}],
                  "first_records":[{"species_key":"taxon:42","taxon_id":42,"common_name":"Pink sundew","date":"2026-11-04","photo_id":"photo-1","hike_id":"hike-1","first_type":"first_ever"}],
                  "first_at_place":[],"first_this_year":[],"rediscoveries":[],
                  "season":{"phenophase_counts":{"flowering":1},"species":[{"species_key":"taxon:42","name":"Pink sundew","phases":["flowering"],"photo_ids":["photo-1"]}]},
                  "milestones":[],"open_questions":[],"monthly_sequence":[],"guidance":"Counts use dated journal records."
                }
                """#.utf8
            )
        )

        XCTAssertEqual(snapshot.period.label, "November 2026")
        XCTAssertEqual(snapshot.summary.outingCount, 2)
        XCTAssertEqual(snapshot.summary.miles, 5.4, accuracy: 0.001)
        XCTAssertEqual(snapshot.cover.photoID, "photo-1")
        XCTAssertEqual(snapshot.hiddenPhotoIDs, ["photo-2"])
        XCTAssertEqual(snapshot.hiddenPhotos.first?.commonName, "Orchid")
        XCTAssertEqual(snapshot.firstRecords.first?.firstType, "first_ever")
        XCTAssertEqual(snapshot.season.phenophaseCounts["flowering"], 1)
    }

    func testFieldChecklistSnapshotDecodesStableReferencesAndTombstones() throws {
        let snapshot = try JSONDecoder().decode(
            FieldChecklistSnapshot.self,
            from: Data(
                #"""
                {
                  "checklists": [{
                    "id": "list-1", "title": "Orchids", "kind": "species", "revision": 3,
                    "deleted_at": null,
                    "entries": [{
                      "id": "entry-1", "checklist_id": "list-1", "reference_id": "inat:42",
                      "name": "Orchid", "scientific_name": "Orchidaceae example", "taxon_id": 42,
                      "position": 0, "revision": 2, "deleted_at": null
                    }]
                  }]
                }
                """#.utf8
            )
        )

        let checklist = try XCTUnwrap(snapshot.checklists.first)
        let entry = try XCTUnwrap(checklist.entries.first)
        XCTAssertEqual(checklist.id, "list-1")
        XCTAssertEqual(checklist.revision, 3)
        XCTAssertEqual(entry.checklistID, checklist.id)
        XCTAssertEqual(entry.referenceID, "inat:42")
        XCTAssertEqual(entry.taxonID, 42)
        XCTAssertNil(entry.deletedAt)
    }

    func testFieldChecklistOperationUsesServerOperationShape() throws {
        let operation = FieldChecklistOperation(
            operationID: "op-1", type: "put_entry", targetID: nil,
            expectedRevision: 4, title: nil, list: nil,
            entry: FieldChecklistEntryPayload(
                id: "entry-1", checklistID: "list-1", referenceID: "inat:42",
                name: "Orchid", scientificName: "Orchidaceae example", taxonID: 42, position: 1
            )
        )
        let encoder = JSONEncoder()
        encoder.keyEncodingStrategy = .convertToSnakeCase
        let object = try XCTUnwrap(
            JSONSerialization.jsonObject(with: encoder.encode(operation)) as? [String: Any]
        )
        let entry = try XCTUnwrap(object["entry"] as? [String: Any])

        XCTAssertEqual(object["operation_id"] as? String, "op-1")
        XCTAssertEqual(object["type"] as? String, "put_entry")
        XCTAssertEqual(object["expected_revision"] as? Int, 4)
        XCTAssertEqual(entry["checklist_id"] as? String, "list-1")
        XCTAssertEqual(entry["taxon_id"] as? Int, 42)
    }

    func testDecodesAdditiveMobileConfiguration() throws {
        let data = Data(
            #"""
            {
              "web_url": "https://hikejournal.example",
              "api_version": "0.8.6",
              "capabilities": ["offline_sync", "apple_auth", "offline_sync"],
              "contract_version": "1",
              "compatibility": {
                "minimum_android_version": null,
                "recommended_android_version": "0.8.6"
              },
              "authentication": {
                "mode": "google",
                "google_client_id": "server.apps.googleusercontent.com"
              }
            }
            """#.utf8
        )

        let configuration = try JSONDecoder.hikeJournal.decode(MobileConfiguration.self, from: data)

        XCTAssertEqual(configuration.webURL.host, "hikejournal.example")
        XCTAssertEqual(configuration.apiVersion, "0.8.6")
        XCTAssertEqual(configuration.capabilities, ["offline_sync", "apple_auth"])
        XCTAssertEqual(configuration.contractVersion, "1")
        XCTAssertEqual(configuration.authentication.mode, "google")
        XCTAssertEqual(configuration.compatibility.recommendedAndroidVersion, "0.8.6")
        XCTAssertNil(configuration.compatibility.minimumIOSVersion)
    }

    func testDecodesProviderNeutralSessionWithoutBreakingLegacyFields() throws {
        let payload = try JSONDecoder.hikeJournal.decode(
            MobileSessionPayload.self,
            from: Data(
                #"""
                {
                  "access_token": "access-value",
                  "refresh_token": "refresh-value",
                  "expires_in": 1200,
                  "token_type": "Bearer",
                  "account": {
                    "subject": "apple:000123",
                    "email": "relay@privaterelay.appleid.com",
                    "display_name": "Avery",
                    "picture_url": "",
                    "user_id": "00000000-0000-0000-0000-000000000123",
                    "identity_provider": "apple"
                  }
                }
                """#.utf8
            )
        )
        let obtainedAt = Date(timeIntervalSince1970: 1_000)
        let session = AuthSession(payload: payload, obtainedAt: obtainedAt)

        XCTAssertEqual(session.account.subject, "apple:000123")
        XCTAssertEqual(session.account.userID, "00000000-0000-0000-0000-000000000123")
        XCTAssertEqual(session.account.identityProvider, "apple")
        XCTAssertNil(session.account.pictureURL)
        XCTAssertFalse(session.needsRefresh(at: obtainedAt.addingTimeInterval(1_100)))
        XCTAssertTrue(session.needsRefresh(at: obtainedAt.addingTimeInterval(1_141)))
    }

    func testEncodesAppleNonceContractWithServerKeys() throws {
        let request = AppleAuthenticationRequest(
            identityToken: "signed.identity.token",
            deviceID: "device-12345678",
            nonce: "raw-nonce-1234567890",
            displayName: "River Hiker"
        )

        let object = try XCTUnwrap(
            JSONSerialization.jsonObject(with: JSONEncoder().encode(request)) as? [String: String]
        )

        XCTAssertEqual(object["identity_token"], "signed.identity.token")
        XCTAssertEqual(object["device_id"], "device-12345678")
        XCTAssertEqual(object["nonce"], "raw-nonce-1234567890")
        XCTAssertEqual(object["display_name"], "River Hiker")
    }

    func testDecodesServerAuthoritativeLifetimeWithoutUpgradePrompt() throws {
        let entitlement = try JSONDecoder.hikeJournal.decode(
            EntitlementSnapshot.self,
            from: entitlementData(
                plan: "lifetime",
                source: "google_play_legacy",
                billingPeriod: "lifetime",
                status: "active",
                expiresAt: nil
            )
        )

        XCTAssertEqual(entitlement.plan, .lifetime)
        XCTAssertEqual(entitlement.source, .googlePlayLegacy)
        XCTAssertEqual(entitlement.billingPeriod, .lifetime)
        XCTAssertFalse(entitlement.shouldOfferUpgrade)
        XCTAssertTrue(entitlement.allows("offline_maps"))
        XCTAssertNil(entitlement.limits.cloudHikes)
    }

    func testUnknownPlanAndFeatureFailClosed() throws {
        let entitlement = try JSONDecoder.hikeJournal.decode(
            EntitlementSnapshot.self,
            from: entitlementData(
                plan: "future_plan",
                source: "future_source",
                billingPeriod: nil,
                status: "future_status",
                expiresAt: "2026-09-21T12:00:00.123Z"
            )
        )

        XCTAssertEqual(entitlement.plan, .unknown("future_plan"))
        XCTAssertEqual(entitlement.status, .unknown("future_status"))
        XCTAssertFalse(entitlement.shouldOfferUpgrade)
        XCTAssertFalse(entitlement.allows("unannounced_feature"))
        XCTAssertNotNil(entitlement.expiresAt)
    }

    func testStoredSessionRoundTripsDeterministically() throws {
        let account = AuthAccount(
            subject: "google-subject",
            email: "hiker@example.com",
            displayName: "Hiker",
            pictureURL: URL(string: "https://images.example/hiker.jpg"),
            userID: "00000000-0000-0000-0000-000000000001",
            identityProvider: "google"
        )
        let original = AuthSession(
            accessToken: "access",
            refreshToken: "refresh",
            expiresIn: 1_200,
            account: account,
            obtainedAt: Date(timeIntervalSince1970: 1_777_777_777)
        )
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .millisecondsSince1970
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .millisecondsSince1970

        let restored = try decoder.decode(AuthSession.self, from: encoder.encode(original))

        XCTAssertEqual(restored, original)
    }

    private func entitlementData(
        plan: String,
        source: String,
        billingPeriod: String?,
        status: String,
        expiresAt: String?
    ) throws -> Data {
        let payload: [String: Any] = [
            "plan": plan,
            "source": source,
            "billing_period": billingPeriod.map { $0 as Any } ?? NSNull(),
            "status": status,
            "product_id": "com.hikejournal.app.plus.annual",
            "expires_at": expiresAt.map { $0 as Any } ?? NSNull(),
            "grace_expires_at": NSNull(),
            "limits": ["cloud_hikes": NSNull(), "cloud_media": 10_000],
            "usage": ["cloud_hikes": 9, "cloud_media": 47],
            "features": ["offline_maps": true, "field_briefing": true],
            "policy": ["version": "2026-08-21", "android_paid_compatibility": "observe_only"]
        ]
        return try JSONSerialization.data(withJSONObject: payload)
    }
}
