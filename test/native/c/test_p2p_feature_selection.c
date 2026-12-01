#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int failures = 0;
static int checks = 0;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_init(thread, NULL) == 0, "initialize TPipe");

    tpipe_handle_t transport = TPipe_P2PTransport_create(thread);
    check(transport != 0, "create P2PTransport with pipe disabled");
    if (transport != 0) {
        check(TPipe_P2PTransport_setTransportAddress(
                  thread, transport, "\"https://p2p.example\"") == 0,
              "set P2P transport address");

        char address[128] = {0};
        int address_size = (int)sizeof(address);
        int address_status = TPipe_P2PTransport_getTransportAddress(
            thread, transport, address, &address_size);
        check(address_status == 0 && strcmp(address, "\"https://p2p.example\"") == 0,
              "read P2P transport address");

        tpipe_handle_t descriptor = TPipe_P2PDescriptor_create(thread);
        check(descriptor != 0, "create P2PDescriptor with pipeline disabled");
        if (descriptor != 0) {
            check(TPipe_P2PDescriptor_setTransportHandle(thread, descriptor, transport) == 0,
                  "set P2PDescriptor nested transport");
            check(TPipe_P2PDescriptor_getTransportHandle(thread, descriptor) == transport,
                  "read aliased P2PDescriptor nested transport");
            check(TPipe_P2PDescriptor_release(thread, descriptor) == 0,
                  "release P2PDescriptor");
        }

        check(TPipe_P2PTransport_release(thread, transport) == 0,
              "release P2PTransport");
    }

    tpipe_handle_t request = TPipe_AgentRequest_create(thread);
    check(request != 0, "create AgentRequest with pipe disabled");
    if (request != 0) {
        check(TPipe_AgentRequest_setAgentName(thread, request, "\"p2p-only-agent\"") == 0,
              "set AgentRequest name with PCP disabled");

        char agent_name[128] = {0};
        int agent_name_size = (int)sizeof(agent_name);
        int agent_name_status = TPipe_AgentRequest_getAgentName(
            thread, request, agent_name, &agent_name_size);
        check(agent_name_status == 0 && strcmp(agent_name, "\"p2p-only-agent\"") == 0,
              "read AgentRequest name with PCP disabled");
        check(TPipe_AgentRequest_release(thread, request) == 0,
              "release AgentRequest");
    }

    tpipe_handle_t trusted_source = TPipe_TrustedRegistrySource_create(thread);
    check(trusted_source != 0,
          "create TrustedRegistrySource with pipe disabled");
    if (trusted_source != 0) {
        tpipe_handle_t admission_policy =
            TPipe_P2PTrustedRegistryAdmissionPolicy_create(thread);
        check(admission_policy != 0,
              "create P2P admission policy with pipe disabled");
        if (admission_policy != 0) {
            check(TPipe_TrustedRegistrySource_setAdmissionPolicyHandle(
                      thread, trusted_source, admission_policy) == 0,
                  "set TrustedRegistrySource admission policy");
            check((tpipe_handle_t)TPipe_TrustedRegistrySource_getAdmissionPolicyHandle(
                      thread, trusted_source) == admission_policy,
                  "read aliased TrustedRegistrySource admission policy");

            check(TPipe_TrustedRegistrySource_setRequireVerificationEvidence(
                      thread, trusted_source, 1, 1) == 0,
                  "set nullable verification-evidence policy");
            int require_evidence = -1;
            int require_evidence_has_value = -1;
            int evidence_status =
                TPipe_TrustedRegistrySource_getRequireVerificationEvidence(
                    thread, trusted_source, &require_evidence,
                    &require_evidence_has_value);
            check(evidence_status == 0 && require_evidence == 1 &&
                      require_evidence_has_value == 1,
                  "read verification-evidence policy");
            check(TPipe_TrustedRegistrySource_setRequireVerificationEvidence(
                      thread, trusted_source, 0, 0) == 0,
                  "clear nullable verification-evidence policy");
            evidence_status =
                TPipe_TrustedRegistrySource_getRequireVerificationEvidence(
                    thread, trusted_source, &require_evidence,
                    &require_evidence_has_value);
            check(evidence_status == 0 && require_evidence == 0 &&
                      require_evidence_has_value == 0,
                  "read cleared verification-evidence policy");

            check(TPipe_TrustedRegistrySource_setMinimumRemainingLeaseMillis(
                      thread, trusted_source, 2500L, 1) == 0,
                  "set nullable minimum remaining lease");
            int64_t minimum_lease_millis = -1;
            int minimum_lease_has_value = -1;
            int lease_status =
                TPipe_TrustedRegistrySource_getMinimumRemainingLeaseMillis(
                    thread, trusted_source, &minimum_lease_millis,
                    &minimum_lease_has_value);
            check(lease_status == 0 && minimum_lease_millis == 2500L &&
                      minimum_lease_has_value == 1,
                  "read minimum remaining lease");
            check(TPipe_TrustedRegistrySource_setMinimumRemainingLeaseMillis(
                      thread, trusted_source, 0L, 0) == 0,
                  "clear nullable minimum remaining lease");
            lease_status =
                TPipe_TrustedRegistrySource_getMinimumRemainingLeaseMillis(
                    thread, trusted_source, &minimum_lease_millis,
                    &minimum_lease_has_value);
            check(lease_status == 0 && minimum_lease_millis == 0L &&
                      minimum_lease_has_value == 0,
                  "read cleared minimum remaining lease");

            check(TPipe_P2PTrustedRegistryAdmissionPolicy_release(
                      thread, admission_policy) == 0,
                  "release P2P admission policy");
        }
        check(TPipe_TrustedRegistrySource_release(thread, trusted_source) == 0,
              "release TrustedRegistrySource");
    }

    tpipe_handle_t grid_transport = TPipe_P2PTransport_create(thread);
    check(grid_transport != 0,
          "create Grid bootstrap transport with pipe disabled");
    if (grid_transport != 0) {
        check(TPipe_P2PTransport_setTransportAddress(
                  thread, grid_transport, "\"https://grid-catalog.example\"") == 0,
              "set Grid bootstrap transport address");

        tpipe_handle_t bootstrap_config =
            TPipe_DistributionGridBootstrapCatalog_create(thread);
        check(bootstrap_config != 0,
              "create DistributionGrid bootstrap configuration without pipe");
        if (bootstrap_config != 0) {
            check(TPipe_DistributionGridBootstrapCatalog_setSourceId(
                      thread, bootstrap_config, "abi-grid-catalog") == 0,
                  "set DistributionGrid bootstrap source id");
            check(TPipe_DistributionGridBootstrapCatalog_setTransportHandle(
                      thread, bootstrap_config, grid_transport) == 0,
                  "set DistributionGrid bootstrap transport");
            check(TPipe_DistributionGridBootstrapCatalog_setTransportHandle(
                      thread, bootstrap_config, 0) == -3,
                  "reject clearing non-null DistributionGrid bootstrap transport");
            check((tpipe_handle_t)TPipe_DistributionGridBootstrapCatalog_getTransportHandle(
                      thread, bootstrap_config) == grid_transport,
                  "preserve DistributionGrid bootstrap transport after rejected clear");

            tpipe_handle_t bootstrap_source =
                TPipe_HostedRegistryDefaults_bootstrapCatalogSource(
                    thread, bootstrap_config);
            check(bootstrap_source != 0,
                  "build DistributionGrid bootstrap source with P2P and Grid selected");
            if (bootstrap_source != 0) {
                check(TPipe_DistributionGridBootstrapCatalogSource_release(
                          thread, bootstrap_source) == 0,
                      "release DistributionGrid bootstrap source");
            }
            check(TPipe_DistributionGridBootstrapCatalog_release(
                      thread, bootstrap_config) == 0,
                  "release DistributionGrid bootstrap configuration");
        }
        check(TPipe_P2PTransport_release(thread, grid_transport) == 0,
              "release Grid bootstrap transport");
    }

    tpipe_handle_t listing_defaults = TPipe_PublicListingDefaults_create(thread);
    check(listing_defaults != 0, "create PublicListingDefaults with pipe disabled");
    if (listing_defaults != 0) {
        check(TPipe_PublicListingDefaults_setTitle(thread, listing_defaults, "p2p-only-listing") == 0,
              "set PublicListingDefaults title");

        char title[128] = {0};
        int title_size = (int)sizeof(title);
        int title_status = TPipe_PublicListingDefaults_getTitle(
            thread, listing_defaults, title, &title_size);
        check(title_status == 0 && strcmp(title, "p2p-only-listing") == 0,
              "read PublicListingDefaults title");

        tpipe_handle_t listing_options =
            TPipe_HostedRegistryDefaults_publicListingOptions(thread, listing_defaults);
        check(listing_options != 0,
              "build DistributionGrid public listing options with P2P and Grid selected");
        if (listing_options != 0) {
            check(TPipe_DistributionGridPublicListingOptions_release(
                      thread, listing_options) == 0,
                  "release DistributionGrid public listing options");
        }
        check(TPipe_PublicListingDefaults_release(thread, listing_defaults) == 0,
              "release PublicListingDefaults");
    }

    check(TPipe_shutdown(thread) == 0, "shutdown TPipe");
    check(TPipe_finalize(thread) == 0, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
