package com.ambientprescription.data.models.fhir

import com.ambientprescription.data.models.*
import com.google.gson.GsonBuilder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Maps [PrescriptionData] + [RecordingSession] to a FHIR R4 Bundle JSON string.
 *
 * Resources generated:
 *  - Bundle (type: document)
 *  - Composition (prescription document header)
 *  - Patient (anonymous by default — ID only; name if captured)
 *  - Practitioner (doctor)
 *  - Condition (chief complaints + findings)
 *  - Observation (lab results)
 *  - ServiceRequest (lab tests ordered)
 *  - MedicationRequest × n (one per medicine)
 *  - DocumentReference (raw audio transcript link — URI only)
 *
 * This is a JSON representation aligned with FHIR R4 spec.
 * For full HAPI FHIR object model, see FhirHapiMapper.kt (alternative implementation).
 */
object FhirBundleMapper {

    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun toFhirBundle(prescription: PrescriptionData, session: RecordingSession): String {
        val patientId = "patient-${session.id.take(8)}"
        val practitionerId = "practitioner-${session.id.take(8)}"
        val compositionId = "composition-${session.id.take(8)}"

        val entries = mutableListOf<Map<String, Any>>()

        // Patient resource
        val patient = fhirPatient(patientId, prescription.patientName)
        entries.add(bundleEntry("Patient/$patientId", patient))

        // Practitioner resource
        val practitioner = fhirPractitioner(practitionerId, prescription.doctorName)
        entries.add(bundleEntry("Practitioner/$practitionerId", practitioner))

        // Conditions (chief complaints)
        val conditionIds = mutableListOf<String>()
        prescription.chiefComplaints.forEach { complaint ->
            val condId = "condition-${UUID.randomUUID().toString().take(8)}"
            conditionIds.add(condId)
            entries.add(bundleEntry("Condition/$condId",
                fhirCondition(condId, patientId, complaint, "chief-complaint")))
        }

        // Conditions (findings)
        prescription.findings.forEach { finding ->
            val condId = "condition-${UUID.randomUUID().toString().take(8)}"
            conditionIds.add(condId)
            entries.add(bundleEntry("Condition/$condId",
                fhirCondition(condId, patientId, "${finding.system}: ${finding.description}", "encounter-diagnosis")))
        }

        // Observations (lab results)
        val obsIds = mutableListOf<String>()
        prescription.labReports.forEach { result ->
            val obsId = "observation-${UUID.randomUUID().toString().take(8)}"
            obsIds.add(obsId)
            entries.add(bundleEntry("Observation/$obsId",
                fhirObservation(obsId, patientId, result)))
        }

        // ServiceRequests (lab tests ordered)
        val srIds = mutableListOf<String>()
        prescription.labTestsOrdered.forEach { test ->
            val srId = "servicerequest-${UUID.randomUUID().toString().take(8)}"
            srIds.add(srId)
            entries.add(bundleEntry("ServiceRequest/$srId",
                fhirServiceRequest(srId, patientId, practitionerId, test)))
        }

        // MedicationRequests
        val mrIds = mutableListOf<String>()
        prescription.medicines.forEach { med ->
            val mrId = "medicationrequest-${UUID.randomUUID().toString().take(8)}"
            mrIds.add(mrId)
            entries.add(bundleEntry("MedicationRequest/$mrId",
                fhirMedicationRequest(mrId, patientId, practitionerId, med)))
        }

        // Composition
        val composition = fhirComposition(
            compositionId, patientId, practitionerId,
            conditionIds, obsIds, srIds, mrIds,
            prescription.advice, prescription.followUpDate
        )
        // Insert composition first
        entries.add(0, bundleEntry("Composition/$compositionId", composition))

        val bundle = mapOf(
            "resourceType" to "Bundle",
            "id" to session.id,
            "meta" to mapOf("lastUpdated" to today),
            "type" to "document",
            "timestamp" to today,
            "entry" to entries
        )

        return gson.toJson(bundle)
    }

    // ─── Resource builders ────────────────────────────────────────────────────

    private fun fhirPatient(id: String, name: String): Map<String, Any> = mapOf(
        "resourceType" to "Patient",
        "id" to id,
        "name" to listOf(mapOf("text" to name.ifBlank { "Anonymous Patient" }))
    )

    private fun fhirPractitioner(id: String, name: String): Map<String, Any> = mapOf(
        "resourceType" to "Practitioner",
        "id" to id,
        "name" to listOf(mapOf("text" to name.ifBlank { "Consulting Doctor" }))
    )

    private fun fhirCondition(
        id: String, patientId: String, text: String, category: String
    ): Map<String, Any> = mapOf(
        "resourceType" to "Condition",
        "id" to id,
        "clinicalStatus" to mapOf(
            "coding" to listOf(mapOf("system" to "http://terminology.hl7.org/CodeSystem/condition-clinical",
                "code" to "active"))
        ),
        "category" to listOf(mapOf(
            "coding" to listOf(mapOf(
                "system" to "http://terminology.hl7.org/CodeSystem/condition-category",
                "code" to category
            ))
        )),
        "code" to mapOf("text" to text),
        "subject" to mapOf("reference" to "Patient/$patientId"),
        "recordedDate" to today
    )

    private fun fhirObservation(id: String, patientId: String, result: LabResult): Map<String, Any> {
        val obs = mutableMapOf<String, Any>(
            "resourceType" to "Observation",
            "id" to id,
            "status" to "final",
            "code" to mapOf("text" to result.testName),
            "subject" to mapOf("reference" to "Patient/$patientId"),
            "effectiveDateTime" to today
        )
        if (result.value.isNotBlank()) {
            val valueQuantity = mutableMapOf<String, Any>("value" to (result.value.toDoubleOrNull() ?: result.value))
            if (result.unit.isNotBlank()) valueQuantity["unit"] = result.unit
            obs["valueQuantity"] = valueQuantity
        }
        if (result.referenceRange.isNotBlank()) {
            obs["referenceRange"] = listOf(mapOf("text" to result.referenceRange))
        }
        if (result.interpretation.isNotBlank()) {
            obs["interpretation"] = listOf(mapOf("text" to result.interpretation))
        }
        return obs
    }

    private fun fhirServiceRequest(
        id: String, patientId: String, practitionerId: String, test: LabTest
    ): Map<String, Any> = mapOf(
        "resourceType" to "ServiceRequest",
        "id" to id,
        "status" to "active",
        "intent" to "order",
        "priority" to test.urgency.lowercase(),
        "code" to mapOf("text" to test.testName),
        "subject" to mapOf("reference" to "Patient/$patientId"),
        "requester" to mapOf("reference" to "Practitioner/$practitionerId"),
        "occurrenceDateTime" to today,
        "note" to listOf(mapOf("text" to test.instructions)).filter { (it["text"] as String).isNotBlank() }
    )

    private fun fhirMedicationRequest(
        id: String, patientId: String, practitionerId: String, med: Medicine
    ): Map<String, Any> {
        val doseInstruction = mutableMapOf<String, Any>()
        if (med.frequency.isNotBlank()) {
            doseInstruction["text"] = "${med.dosage} ${med.form} ${med.frequency} ${med.route}".trim()
        }
        if (med.instructions.isNotBlank()) {
            doseInstruction["additionalInstruction"] = listOf(mapOf("text" to med.instructions))
        }

        val mr = mutableMapOf<String, Any>(
            "resourceType" to "MedicationRequest",
            "id" to id,
            "status" to "active",
            "intent" to "order",
            "medicationCodeableConcept" to mapOf(
                "text" to med.drugName,
                "coding" to listOf(
                    mapOf("display" to if (med.brandName.isNotBlank()) "${med.drugName} (${med.brandName})" else med.drugName)
                )
            ),
            "subject" to mapOf("reference" to "Patient/$patientId"),
            "requester" to mapOf("reference" to "Practitioner/$practitionerId"),
            "authoredOn" to today
        )
        if (doseInstruction.isNotEmpty()) {
            mr["dosageInstruction"] = listOf(doseInstruction)
        }
        if (med.duration.isNotBlank() || med.quantity.isNotBlank()) {
            mr["dispenseRequest"] = mapOf(
                "quantity" to mapOf("value" to (med.quantity.toIntOrNull() ?: 0)),
                "expectedSupplyDuration" to mapOf("value" to med.duration, "unit" to "days")
            )
        }
        return mr
    }

    private fun fhirComposition(
        id: String,
        patientId: String,
        practitionerId: String,
        conditionIds: List<String>,
        obsIds: List<String>,
        srIds: List<String>,
        mrIds: List<String>,
        advice: String,
        followUpDate: String
    ): Map<String, Any> {
        val sections = mutableListOf<Map<String, Any>>()

        if (conditionIds.isNotEmpty()) {
            sections.add(mapOf(
                "title" to "Diagnoses & Complaints",
                "code" to mapOf("text" to "Problem List"),
                "entry" to conditionIds.map { mapOf("reference" to "Condition/$it") }
            ))
        }
        if (obsIds.isNotEmpty()) {
            sections.add(mapOf(
                "title" to "Lab Results",
                "code" to mapOf("text" to "Diagnostic Report"),
                "entry" to obsIds.map { mapOf("reference" to "Observation/$it") }
            ))
        }
        if (srIds.isNotEmpty()) {
            sections.add(mapOf(
                "title" to "Lab Tests Ordered",
                "code" to mapOf("text" to "Plan of Care"),
                "entry" to srIds.map { mapOf("reference" to "ServiceRequest/$it") }
            ))
        }
        if (mrIds.isNotEmpty()) {
            sections.add(mapOf(
                "title" to "Medications",
                "code" to mapOf("text" to "Medications"),
                "entry" to mrIds.map { mapOf("reference" to "MedicationRequest/$it") }
            ))
        }
        if (advice.isNotBlank() || followUpDate.isNotBlank()) {
            sections.add(mapOf(
                "title" to "Advice & Follow-up",
                "text" to mapOf(
                    "status" to "generated",
                    "div" to "<div>${advice}<br/>Follow-up: $followUpDate</div>"
                )
            ))
        }

        return mapOf(
            "resourceType" to "Composition",
            "id" to id,
            "status" to "final",
            "type" to mapOf("coding" to listOf(mapOf(
                "system" to "http://loinc.org",
                "code" to "57833-6",
                "display" to "Prescription for medication"
            ))),
            "date" to today,
            "author" to listOf(mapOf("reference" to "Practitioner/$practitionerId")),
            "subject" to mapOf("reference" to "Patient/$patientId"),
            "title" to "Ambulatory Prescription",
            "section" to sections
        )
    }

    private fun bundleEntry(fullUrl: String, resource: Map<String, Any>): Map<String, Any> =
        mapOf("fullUrl" to fullUrl, "resource" to resource)
}
