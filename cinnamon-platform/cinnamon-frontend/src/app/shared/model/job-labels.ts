/**
 * Display names of the jobs in the pipeline, where the key is the name of the job.
 */
export const JobLabels: Record<string, string> = {
    anonymization: "Tabular Anonymization",
    synthetization: "Synthetization",
    technical_evaluation: "Technical Evaluation",
    risk_evaluation: "Risk Evaluation of the synthesized dataset",
    risk_evaluation_o: "Privacy Score Calculation of the original dataset",
    text_anonymization: "Text Anonymization",
};
