package uk.gov.hmcts.reform.iacasepaymentsapi.domain.handlers.presubmit;

import static java.util.Objects.requireNonNull;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AppealType.EA;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AppealType.EU;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AppealType.HU;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AppealType.PA;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.APPEAL_TYPE;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.DECISION_TYPE_CHANGED_WITH_REFUND_FLAG;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.HAS_SERVICE_REQUEST_ALREADY;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.IS_ADMIN;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.JOURNEY_TYPE;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.PAYMENT_STATUS;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.REFUND_CONFIRMATION_APPLIED;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.REQUEST_FEE_REMISSION_FLAG_FOR_SERVICE_REQUEST;
import static uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCaseDefinition.SERVICE_REQUEST_REFERENCE;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AppealType;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.AsylumCase;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.JourneyType;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.ccd.Event;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.ccd.callback.Callback;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.ccd.callback.PreSubmitCallbackResponse;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.ccd.callback.PreSubmitCallbackStage;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.ccd.field.YesOrNo;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.fee.Fee;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.payment.PaymentStatus;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.entities.payment.ServiceRequestResponse;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.handlers.PreSubmitCallbackHandler;
import uk.gov.hmcts.reform.iacasepaymentsapi.domain.service.FeeService;
import uk.gov.hmcts.reform.iacasepaymentsapi.infrastructure.service.ServiceRequestService;

@Component
@Slf4j
public class CreateServiceRequestHandler implements PreSubmitCallbackHandler<AsylumCase> {

    private final ServiceRequestService serviceRequestService;
    private final FeeService feeService;

    public CreateServiceRequestHandler(
        ServiceRequestService serviceRequestService,
        FeeService feeService
    ) {
        this.serviceRequestService = serviceRequestService;
        this.feeService = feeService;
    }

    @Override
    public boolean canHandle(
        PreSubmitCallbackStage callbackStage, Callback<AsylumCase> callback
    ) {
        requireNonNull(callbackStage, "callbackStage must not be null");
        requireNonNull(callback, "callback must not be null");

        if (callbackStage != PreSubmitCallbackStage.ABOUT_TO_SUBMIT) {
            return false;
        }

        Event event = callback.getEvent();

        if (Arrays.asList(Event.SUBMIT_APPEAL, Event.GENERATE_SERVICE_REQUEST).contains(event)) {
            return true;
        }

        if (Arrays.asList(Event.PAYMENT_APPEAL, Event.RECORD_REMISSION_DECISION).contains(event)) {
            AsylumCase asylumCase = callback.getCaseDetails().getCaseData();
            YesOrNo hasServiceRequestAlready = asylumCase.read(HAS_SERVICE_REQUEST_ALREADY, YesOrNo.class)
                .orElse(YesOrNo.NO);
            return hasServiceRequestAlready != YesOrNo.YES;
        }

        return false;
        return callbackStage == PreSubmitCallbackStage.ABOUT_TO_SUBMIT
            && Arrays.asList(Event.SUBMIT_APPEAL, Event.GENERATE_SERVICE_REQUEST, Event.RECORD_REMISSION_DECISION)
            .contains(callback.getEvent())
            && !isInternalCase(callback.getCaseDetails().getCaseData());
    }

    @Override
    public PreSubmitCallbackResponse<AsylumCase> handle(
        PreSubmitCallbackStage callbackStage, Callback<AsylumCase> callback
    ) {
        if (!canHandle(callbackStage, callback)) {
            throw new IllegalStateException("Cannot handle callback");
        }

        final AsylumCase asylumCase = callback.getCaseDetails().getCaseData();

        Fee fee;
        if (FeesHelper.feeExistsForDecisionType(asylumCase)) {
            fee = FeesHelper.readExistingFee(asylumCase);
        } else {
            fee = FeesHelper.findFeeByHearingType(feeService, asylumCase);
        }

        YesOrNo requestFeeRemissionFlagForServiceRequest =
            asylumCase.read(REQUEST_FEE_REMISSION_FLAG_FOR_SERVICE_REQUEST, YesOrNo.class)
            .orElse(YesOrNo.NO);

        PaymentStatus paymentStatus = asylumCase.read(PAYMENT_STATUS, PaymentStatus.class)
            .orElse(PaymentStatus.PAYMENT_PENDING);

        if (isWaysToPay(callback)
            && requestFeeRemissionFlagForServiceRequest != YesOrNo.YES
            && (paymentStatus != PaymentStatus.PAID
                || asylumCase.read(REFUND_CONFIRMATION_APPLIED, YesOrNo.class).orElse(YesOrNo.NO).equals(YesOrNo.YES))
            && !isInternalCase(asylumCase)) {

            try {
                ServiceRequestResponse serviceRequestResponse = serviceRequestService
                    .getExistingUnpaidServiceRequest(callback, fee)
                    .orElseGet(() -> serviceRequestService.createServiceRequest(callback, fee));

                asylumCase.write(SERVICE_REQUEST_REFERENCE, serviceRequestResponse.getServiceRequestReference());
                asylumCase.write(HAS_SERVICE_REQUEST_ALREADY, YesOrNo.YES);
                //Resetting the flag after service request is made. To make another service request decision type need to
                //be changed and 'refund' as fee tribunal action selected.
                asylumCase.clear(DECISION_TYPE_CHANGED_WITH_REFUND_FLAG);
                asylumCase.clear(REFUND_CONFIRMATION_APPLIED);
            } catch (Exception e) {
                log.error("Failed to create service request for case reference: {}. "
                              + "{} event will continue without a service request. Error: {}",
                          callback.getCaseDetails().getId(), callback.getEvent(), e.getMessage());
            }
        } else {
            log.info("Skipping Service Request creation for the appeal as service request already exists. "
                         + "case reference: {}, serviceRequestReference: {}, hasServiceRequest: {}",
                     callback.getCaseDetails().getId(),
                     asylumCase.read(SERVICE_REQUEST_REFERENCE, String.class).orElse(null),
                     asylumCase.read(HAS_SERVICE_REQUEST_ALREADY, YesOrNo.class).orElse(YesOrNo.NO));
        }

        return new PreSubmitCallbackResponse<>(asylumCase);
    }

    private boolean isWaysToPay(Callback<AsylumCase> callback) {

        List<Event> waysToPayEvents = List.of(
            Event.SUBMIT_APPEAL,
            Event.GENERATE_SERVICE_REQUEST,
            Event.PAYMENT_APPEAL,
            Event.RECORD_REMISSION_DECISION
        );

        return waysToPayEvents.contains(callback.getEvent())
            && isHuEaEuPa(callback.getCaseDetails().getCaseData());
    }

    private boolean isHuEaEuPa(AsylumCase asylumCase) {
        Optional<AppealType> optionalAppealType = asylumCase.read(APPEAL_TYPE, AppealType.class);
        if (optionalAppealType.isPresent()) {
            AppealType appealType = optionalAppealType.get();
            return List.of(HU, EA, EU, PA).contains(appealType);
        }
        return false;
    }

    private boolean isAipJourney(AsylumCase asylumCase) {
        return asylumCase.read(JOURNEY_TYPE, JourneyType.class)
            .map(journeyType -> journeyType == JourneyType.AIP)
            .orElse(false);
    }

    private boolean isInternalCase(AsylumCase asylumCase) {
        return (asylumCase.read(IS_ADMIN, YesOrNo.class)).orElse(YesOrNo.NO) == YesOrNo.YES;
    }
}
