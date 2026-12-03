package uk.gov.hmcts.reform.iacasepaymentsapi.infrastructure.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.JOURNEY_TYPE;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import uk.gov.hmcts.reform.authorisation.generators.AuthTokenGenerator;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCase;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.JourneyType;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.ccd.CaseDetails;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.ccd.callback.Callback;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.fee.Fee;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.fee.FeeDto;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.payment.PaymentGroupDto;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.payment.PaymentGroupsResponse;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.payment.ServiceRequestRequest;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.payment.ServiceRequestResponse;
import uk.gov.hmcts.reform.iacasepaymentsapi.infrastructure.clients.ServiceRequestApi;
import uk.gov.hmcts.reform.iacasepaymentsapi.infrastructure.security.IdentityManagerResponseException;
import uk.gov.hmcts.reform.iacasepaymentsapi.infrastructure.security.RequestUserAccessTokenProvider;
import uk.gov.hmcts.reform.iacasepaymentsapi.infrastructure.security.SystemTokenGenerator;
import uk.gov.hmcts.reform.iacasepaymentsapi.infrastructure.service.exceptions.PaymentServiceRequestException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@SuppressWarnings("unchecked")
class ServiceRequestServiceTest {

    private static final String CODE = "some-code";
    private static final String DESCRIPTION = "some-description";
    private static final String VERSION = "some-version";
    private static final BigDecimal CALCULATED_AMOUNT = new BigDecimal(80);
    private static final String APPELLANT_GIVEN_NAMES = "Name";
    private static final String APPELLANT_FAMILY_NAMES = "Surname";
    private static final String CALLBACK_URL = "some-callback-url";
    private static final String APPEAL_REFERENCE_NUMBER = "EA/00001/01";
    private static final long CASE_ID = 1111222233334444L;

    @Mock SystemTokenGenerator systemTokenGenerator;
    @Mock AuthTokenGenerator serviceAuthorization;
    @Mock RequestUserAccessTokenProvider userAuthorizationProvider;
    @Mock ServiceRequestApi serviceRequestApi;

    @Mock private Callback<AsylumCase> callback;
    @Mock private CaseDetails<AsylumCase> caseDetails;
    @Mock private AsylumCase asylumCase;
    private String token = "token";
    private String serviceToken = "Bearer serviceToken";
    private static final String ERROR_TEST_MESSAGE = "error log test message";


    ArgumentCaptor<String> tokenCaptor = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> serviceTokenCaptor = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<ServiceRequestRequest> serviceRequestRequestArgumentCaptor = ArgumentCaptor
        .forClass(ServiceRequestRequest.class);

    private Fee fee;

    @InjectMocks
    private ServiceRequestService serviceRequestService;

    @BeforeEach
    void setup() {
        serviceRequestService = new ServiceRequestService(systemTokenGenerator,
                                                          serviceAuthorization,
                                                          userAuthorizationProvider,
                                                          serviceRequestApi,
                                                          CALLBACK_URL);

        fee = new Fee(CODE, DESCRIPTION, VERSION, CALCULATED_AMOUNT);
    }

    @Test
    void service_should_throw_on_unable_to_generate_system_user_token() {

        when(systemTokenGenerator.generate()).thenThrow(IdentityManagerResponseException.class);

        assertThrows(IdentityManagerResponseException.class, () -> systemTokenGenerator.generate());
    }

    @Test
    void service_should_throw_on_unable_to_generate_s2s_token() {

        when(systemTokenGenerator.generate()).thenReturn("aSystemUserToken");
        when(serviceAuthorization.generate()).thenThrow(IdentityManagerResponseException.class);

        assertThrows(IdentityManagerResponseException.class, () -> serviceAuthorization.generate());
    }

    @Test
    void should_create_request_for_service_request_and_get_response_for_non_aip_journey() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getCaseData()).thenReturn(asylumCase);
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_GIVEN_NAMES, String.class))
            .thenReturn(Optional.of(APPELLANT_GIVEN_NAMES));
        when(asylumCase.read(AsylumCaseDefinition.APPEAL_REFERENCE_NUMBER, String.class))
            .thenReturn(Optional.of(APPEAL_REFERENCE_NUMBER));
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_FAMILY_NAME, String.class))
            .thenReturn(Optional.of(APPELLANT_FAMILY_NAMES));
        when(asylumCase.read(JOURNEY_TYPE, JourneyType.class))
            .thenReturn(Optional.of(JourneyType.REP));
        when(caseDetails.getId()).thenReturn(CASE_ID);

        when(systemTokenGenerator.generate()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);
        ServiceRequestResponse expectedResponse = ServiceRequestResponse.builder().serviceRequestReference("1234").build();
        when(serviceRequestApi.createServiceRequest(eq(token), eq(serviceToken), any(ServiceRequestRequest.class)))
            .thenReturn(expectedResponse);

        ServiceRequestResponse actualResponse = serviceRequestService.createServiceRequest(callback, fee);

        assertEquals(expectedResponse, actualResponse);
        verify(serviceRequestApi, times(1)).createServiceRequest(tokenCaptor.capture(),
                                                                 serviceTokenCaptor.capture(),
                                                                 serviceRequestRequestArgumentCaptor.capture());

        assertEquals("token", tokenCaptor.getValue());
        assertEquals("Bearer serviceToken", serviceTokenCaptor.getValue());

        ServiceRequestRequest actual = serviceRequestRequestArgumentCaptor.getValue();
        assertEquals(CALLBACK_URL, actual.getCallBackUrl());
        assertEquals("payment", actual.getCasePaymentRequest().getAction());
        assertEquals("Name Surname", actual.getCasePaymentRequest().getResponsibleParty());
        assertEquals("EA/00001/01", actual.getCaseReference());
        assertEquals("1111222233334444", actual.getCcdCaseNumber());
        assertEquals("some-version", actual.getFees()[0].getVersion());
        assertEquals("some-code", actual.getFees()[0].getCode());
        assertEquals(1, actual.getFees()[0].getVolume());
        assertEquals(80, actual.getFees()[0].getCalculatedAmount().intValue());
    }

    @Test
    void should_create_request_for_service_request_without_callback_url_for_aip_journey() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getCaseData()).thenReturn(asylumCase);
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_GIVEN_NAMES, String.class))
            .thenReturn(Optional.of(APPELLANT_GIVEN_NAMES));
        when(asylumCase.read(AsylumCaseDefinition.APPEAL_REFERENCE_NUMBER, String.class))
            .thenReturn(Optional.of(APPEAL_REFERENCE_NUMBER));
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_FAMILY_NAME, String.class))
            .thenReturn(Optional.of(APPELLANT_FAMILY_NAMES));
        when(asylumCase.read(JOURNEY_TYPE, JourneyType.class))
            .thenReturn(Optional.of(JourneyType.AIP));
        when(caseDetails.getId()).thenReturn(CASE_ID);

        when(systemTokenGenerator.generate()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);
        ServiceRequestResponse expectedResponse = ServiceRequestResponse.builder().serviceRequestReference("1234").build();
        when(serviceRequestApi.createServiceRequest(eq(token), eq(serviceToken), any(ServiceRequestRequest.class)))
            .thenReturn(expectedResponse);

        ServiceRequestResponse actualResponse = serviceRequestService.createServiceRequest(callback, fee);

        assertEquals(expectedResponse, actualResponse);
        verify(serviceRequestApi, times(1)).createServiceRequest(tokenCaptor.capture(),
                                                                 serviceTokenCaptor.capture(),
                                                                 serviceRequestRequestArgumentCaptor.capture());

        ServiceRequestRequest actual = serviceRequestRequestArgumentCaptor.getValue();
        assertNull(actual.getCallBackUrl());
        assertEquals("payment", actual.getCasePaymentRequest().getAction());
        assertEquals("Name Surname", actual.getCasePaymentRequest().getResponsibleParty());
    }

    @Test
    void should_create_request_with_callback_url_when_journey_type_not_set() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getCaseData()).thenReturn(asylumCase);
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_GIVEN_NAMES, String.class))
            .thenReturn(Optional.of(APPELLANT_GIVEN_NAMES));
        when(asylumCase.read(AsylumCaseDefinition.APPEAL_REFERENCE_NUMBER, String.class))
            .thenReturn(Optional.of(APPEAL_REFERENCE_NUMBER));
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_FAMILY_NAME, String.class))
            .thenReturn(Optional.of(APPELLANT_FAMILY_NAMES));
        when(asylumCase.read(JOURNEY_TYPE, JourneyType.class))
            .thenReturn(Optional.empty());
        when(caseDetails.getId()).thenReturn(CASE_ID);

        when(systemTokenGenerator.generate()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);
        ServiceRequestResponse expectedResponse = ServiceRequestResponse.builder().serviceRequestReference("1234").build();
        when(serviceRequestApi.createServiceRequest(eq(token), eq(serviceToken), any(ServiceRequestRequest.class)))
            .thenReturn(expectedResponse);

        ServiceRequestResponse actualResponse = serviceRequestService.createServiceRequest(callback, fee);

        assertEquals(expectedResponse, actualResponse);
        verify(serviceRequestApi, times(1)).createServiceRequest(tokenCaptor.capture(),
                                                                 serviceTokenCaptor.capture(),
                                                                 serviceRequestRequestArgumentCaptor.capture());

        ServiceRequestRequest actual = serviceRequestRequestArgumentCaptor.getValue();
        assertEquals(CALLBACK_URL, actual.getCallBackUrl());
    }

    @Test
    void should_throw_feign_exception_service_request_api_throws() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getCaseData()).thenReturn(asylumCase);
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_GIVEN_NAMES, String.class))
            .thenReturn(Optional.of(APPELLANT_GIVEN_NAMES));
        when(asylumCase.read(AsylumCaseDefinition.APPEAL_REFERENCE_NUMBER, String.class))
            .thenReturn(Optional.of(APPEAL_REFERENCE_NUMBER));
        when(asylumCase.read(AsylumCaseDefinition.APPELLANT_FAMILY_NAME, String.class))
            .thenReturn(Optional.of(APPELLANT_FAMILY_NAMES));
        when(caseDetails.getId()).thenReturn(CASE_ID);

        when(systemTokenGenerator.generate()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);
        when(serviceRequestApi.createServiceRequest(eq(token), eq(serviceToken), any(ServiceRequestRequest.class)))
            .thenThrow(FeignException.FeignClientException.class);

        assertThrows(FeignException.FeignClientException.class, () -> serviceRequestService.createServiceRequest(callback, fee));
    }

    @Test
    void should_return_null_in_recover_method() {
        var ex = mock(FeignException.class);
        when(ex.getMessage()).thenReturn(ERROR_TEST_MESSAGE);
        assertThrows(PaymentServiceRequestException.class, () -> serviceRequestService.recover(ex, callback, fee));
    }

    @Test
    void should_return_existing_unpaid_service_request_when_found_with_matching_fee() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getId()).thenReturn(CASE_ID);
        when(userAuthorizationProvider.getAccessToken()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);

        FeeDto feeDto = FeeDto.builder().code(CODE).build();
        PaymentGroupDto paymentGroup = PaymentGroupDto.builder()
            .paymentGroupReference("existing-reference")
            .serviceRequestStatus("Not paid")
            .fees(List.of(feeDto))
            .build();
        PaymentGroupsResponse paymentGroupsResponse = PaymentGroupsResponse.builder()
            .paymentGroups(List.of(paymentGroup))
            .build();

        when(serviceRequestApi.getServiceRequests(token, serviceToken, String.valueOf(CASE_ID)))
            .thenReturn(paymentGroupsResponse);

        Optional<ServiceRequestResponse> result = serviceRequestService.getExistingUnpaidServiceRequest(callback, fee);

        assertTrue(result.isPresent());
        assertEquals("existing-reference", result.get().getServiceRequestReference());
    }

    @Test
    void should_return_empty_when_no_payment_groups_exist() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getId()).thenReturn(CASE_ID);
        when(userAuthorizationProvider.getAccessToken()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);

        when(serviceRequestApi.getServiceRequests(token, serviceToken, String.valueOf(CASE_ID)))
            .thenReturn(null);

        Optional<ServiceRequestResponse> result = serviceRequestService.getExistingUnpaidServiceRequest(callback, fee);

        assertTrue(result.isEmpty());
    }

    @Test
    void should_return_empty_when_payment_groups_list_is_null() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getId()).thenReturn(CASE_ID);
        when(userAuthorizationProvider.getAccessToken()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);

        PaymentGroupsResponse paymentGroupsResponse = PaymentGroupsResponse.builder()
            .paymentGroups(null)
            .build();

        when(serviceRequestApi.getServiceRequests(token, serviceToken, String.valueOf(CASE_ID)))
            .thenReturn(paymentGroupsResponse);

        Optional<ServiceRequestResponse> result = serviceRequestService.getExistingUnpaidServiceRequest(callback, fee);

        assertTrue(result.isEmpty());
    }

    @Test
    void should_return_empty_when_no_unpaid_service_request_exists() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getId()).thenReturn(CASE_ID);
        when(userAuthorizationProvider.getAccessToken()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);

        FeeDto feeDto = FeeDto.builder().code(CODE).build();
        PaymentGroupDto paymentGroup = PaymentGroupDto.builder()
            .paymentGroupReference("existing-reference")
            .serviceRequestStatus("Paid")
            .fees(List.of(feeDto))
            .build();
        PaymentGroupsResponse paymentGroupsResponse = PaymentGroupsResponse.builder()
            .paymentGroups(List.of(paymentGroup))
            .build();

        when(serviceRequestApi.getServiceRequests(token, serviceToken, String.valueOf(CASE_ID)))
            .thenReturn(paymentGroupsResponse);

        Optional<ServiceRequestResponse> result = serviceRequestService.getExistingUnpaidServiceRequest(callback, fee);

        assertTrue(result.isEmpty());
    }

    @Test
    void should_return_empty_when_unpaid_service_request_has_no_matching_fee() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getId()).thenReturn(CASE_ID);
        when(userAuthorizationProvider.getAccessToken()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);

        FeeDto feeDto = FeeDto.builder().code("different-code").build();
        PaymentGroupDto paymentGroup = PaymentGroupDto.builder()
            .paymentGroupReference("existing-reference")
            .serviceRequestStatus("Not paid")
            .fees(List.of(feeDto))
            .build();
        PaymentGroupsResponse paymentGroupsResponse = PaymentGroupsResponse.builder()
            .paymentGroups(List.of(paymentGroup))
            .build();

        when(serviceRequestApi.getServiceRequests(token, serviceToken, String.valueOf(CASE_ID)))
            .thenReturn(paymentGroupsResponse);

        Optional<ServiceRequestResponse> result = serviceRequestService.getExistingUnpaidServiceRequest(callback, fee);

        assertTrue(result.isEmpty());
    }

    @Test
    void should_return_empty_when_unpaid_service_request_has_empty_fees() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getId()).thenReturn(CASE_ID);
        when(userAuthorizationProvider.getAccessToken()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);

        PaymentGroupDto paymentGroup = PaymentGroupDto.builder()
            .paymentGroupReference("existing-reference")
            .serviceRequestStatus("Not paid")
            .fees(Collections.emptyList())
            .build();
        PaymentGroupsResponse paymentGroupsResponse = PaymentGroupsResponse.builder()
            .paymentGroups(List.of(paymentGroup))
            .build();

        when(serviceRequestApi.getServiceRequests(token, serviceToken, String.valueOf(CASE_ID)))
            .thenReturn(paymentGroupsResponse);

        Optional<ServiceRequestResponse> result = serviceRequestService.getExistingUnpaidServiceRequest(callback, fee);

        assertTrue(result.isEmpty());
    }

    @Test
    void should_return_empty_when_api_throws_feign_exception() {
        when(callback.getCaseDetails()).thenReturn(caseDetails);
        when(caseDetails.getId()).thenReturn(CASE_ID);
        when(userAuthorizationProvider.getAccessToken()).thenReturn(token);
        when(serviceAuthorization.generate()).thenReturn(serviceToken);

        when(serviceRequestApi.getServiceRequests(token, serviceToken, String.valueOf(CASE_ID)))
            .thenThrow(FeignException.FeignClientException.class);

        Optional<ServiceRequestResponse> result = serviceRequestService.getExistingUnpaidServiceRequest(callback, fee);

        assertTrue(result.isEmpty());
    }
}
