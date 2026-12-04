from free_text.text_structure import (
    calculate_paired_length,
    calculate_paired_sentence_length,
    calculate_paired_sentence_count,
)
from free_text.rewriting import (
    calculate_ngram_2_overlap,
    calculate_ngram_3_overlap,
    calculate_ngram_5_overlap,
    calculate_distinct_1,
    calculate_distinct_2,
    calculate_distinct_3,
    calculate_token_jaccard,
    calculate_mattr,
    calculate_paired_perplexity,
)
from free_text.semantic_similarity import (
    calculate_embedding_cosine,
    calculate_bertscore_precision,
    calculate_bertscore_recall,
    calculate_bertscore_f1,
)
from free_text.fact_preservation import (
    calculate_paired_coverage,
    calculate_nli_forward_entailment,
    calculate_nli_forward_neutral,
    calculate_nli_forward_contradiction,
    calculate_nli_reverse_entailment,
    calculate_nli_reverse_neutral,
    calculate_nli_reverse_contradiction,
    calculate_qa_forward,
    calculate_qa_reverse,
)
from resemblance.tabular.metrics import (mean, standard_deviation, calculate_variance, calculate_fifth_percentile,
                                         calculate_median, calculate_q1, calculate_q3,
                                         calculate_ninety_fifth_percentile,
                                         skewness, kurtosis, calculate_min, calculate_max,
                                         calculate_density,
                                         calculate_histogram,
                                         calculate_kolmogorov_smirnov, calculate_distinct_values,
                                         calculate_frequencies_plot,
                                         calculate_hellinger_distance,
                                         calculate_columnwise_correlations,
                                         calculate_columnwise_correlations_distance,
                                         visualize_columnwise_correlations,
                                         missing_values_count, 
                                         calculate_mode)

from resemblance.longitudinal.metrics import calculate_observation_length_distribution
from utility.tabular.machine_learning_eval import calculate_machine_learning_utility
from utility.tabular.machine_learning_eval import discriminator_based_evaluation


metric_functions_descriptive = {
    'resemblance': {
        'mean': mean,
        'standard_deviation': standard_deviation,
        'variance': calculate_variance,
        #'skewness': skewness,
        'mode': calculate_mode,
        'distinct_values': calculate_distinct_values,
        'fifth_percentile': calculate_fifth_percentile,
        'median': calculate_median,
        'q1': calculate_q1,
        'q3': calculate_q3,
        'ninety_fifth_percentile': calculate_ninety_fifth_percentile,
        #'kurtosis': kurtosis,
        'minimum': calculate_min,
        'maximum': calculate_max,
        'density': calculate_density,
        'histogram': calculate_histogram,
        'frequency_plot': calculate_frequencies_plot,
        'missing_values_count': missing_values_count
    },
    "utility": {}
}


metric_functions_cross_sectional = {
    'free_text': {
        'text_length_pair_distribution': calculate_paired_length,
        'text_sentence_length_pair_distribution': calculate_paired_sentence_length,
        'text_sentence_count_pair_distribution': calculate_paired_sentence_count,

        'text_ngram_2_distribution': calculate_ngram_2_overlap,
        'text_ngram_3_distribution': calculate_ngram_3_overlap,
        'text_ngram_5_distribution': calculate_ngram_5_overlap,
        'text_distinct_1_distribution': calculate_distinct_1,
        'text_distinct_2_distribution': calculate_distinct_2,
        'text_distinct_3_distribution': calculate_distinct_3,
        'text_jaccard_distribution': calculate_token_jaccard,
        'text_lexical_mattr_distribution': calculate_mattr,
        'text_perplexity_pair_distribution': calculate_paired_perplexity,

        'text_embedding_cosine_distribution': calculate_embedding_cosine,
        'text_bertscore_precision_distribution': calculate_bertscore_precision,
        'text_bertscore_recall_distribution': calculate_bertscore_recall,
        'text_bertscore_f1_distribution': calculate_bertscore_f1,

        'text_pair_attribute_coverage_distribution': calculate_paired_coverage,
        'text_nli_cross_entailment_distribution': calculate_nli_forward_entailment,
        'text_nli_cross_neutral_distribution': calculate_nli_forward_neutral,
        'text_nli_cross_contradiction_distribution': calculate_nli_forward_contradiction,
        'text_nli_cross_reverse_entailment_distribution': calculate_nli_reverse_entailment,
        'text_nli_cross_reverse_neutral_distribution': calculate_nli_reverse_neutral,
        'text_nli_cross_reverse_contradiction_distribution': calculate_nli_reverse_contradiction,
        'text_qa_cross_forward_distribution': calculate_qa_forward,
        'text_qa_cross_reverse_distribution': calculate_qa_reverse,
    },
    'resemblance': {
        'mean': mean,
        'standard_deviation': standard_deviation,
        'variance': calculate_variance,
        #'skewness': skewness,
        'distinct_values': calculate_distinct_values,
        'mode': calculate_mode,
        'fifth_percentile': calculate_fifth_percentile,
        'median': calculate_median,
        'q1': calculate_q1,
        'q3': calculate_q3,
        'ninety_fifth_percentile': calculate_ninety_fifth_percentile,
        #'kurtosis': kurtosis,
        'minimum': calculate_min,
        'maximum': calculate_max,
        'density': calculate_density,
        'histogram': calculate_histogram,
        'kolmogorov_smirnov': calculate_kolmogorov_smirnov,
        'hellinger_distance': calculate_hellinger_distance,
        'frequency_plot': calculate_frequencies_plot,
        'calculate_columnwise_correlations': calculate_columnwise_correlations,
        'calculate_columnwise_correlations_distance': calculate_columnwise_correlations_distance,
        'missing_values_count': missing_values_count,
        'visualize_columnwise_correlations': visualize_columnwise_correlations
    },
    "utility": {
        'machine_learning': calculate_machine_learning_utility,
        'discriminator_based_evaluation': discriminator_based_evaluation

    }
}

metric_functions_longitudinal = {
    'free_text': {
        'text_length_pair_distribution': calculate_paired_length,
        'text_sentence_length_pair_distribution': calculate_paired_sentence_length,
        'text_sentence_count_pair_distribution': calculate_paired_sentence_count,

        'text_ngram_2_distribution': calculate_ngram_2_overlap,
        'text_ngram_3_distribution': calculate_ngram_3_overlap,
        'text_ngram_5_distribution': calculate_ngram_5_overlap,
        'text_distinct_1_distribution': calculate_distinct_1,
        'text_distinct_2_distribution': calculate_distinct_2,
        'text_distinct_3_distribution': calculate_distinct_3,
        'text_jaccard_distribution': calculate_token_jaccard,
        'text_lexical_mattr_distribution': calculate_mattr,
        'text_perplexity_pair_distribution': calculate_paired_perplexity,

        'text_embedding_cosine_distribution': calculate_embedding_cosine,
        'text_bertscore_precision_distribution': calculate_bertscore_precision,
        'text_bertscore_recall_distribution': calculate_bertscore_recall,
        'text_bertscore_f1_distribution': calculate_bertscore_f1,

        'text_pair_attribute_coverage_distribution': calculate_paired_coverage,
        'text_nli_cross_entailment_distribution': calculate_nli_forward_entailment,
        'text_nli_cross_neutral_distribution': calculate_nli_forward_neutral,
        'text_nli_cross_contradiction_distribution': calculate_nli_forward_contradiction,
        'text_nli_cross_reverse_entailment_distribution': calculate_nli_reverse_entailment,
        'text_nli_cross_reverse_neutral_distribution': calculate_nli_reverse_neutral,
        'text_nli_cross_reverse_contradiction_distribution': calculate_nli_reverse_contradiction,
        'text_qa_cross_forward_distribution': calculate_qa_forward,
        'text_qa_cross_reverse_distribution': calculate_qa_reverse,
    },
    'resemblance': {
        'mean': mean,
        'standard_deviation': standard_deviation,
        #'skewness': skewness,
        'fifth_percentile': calculate_fifth_percentile,
        'median': calculate_median,
        'q1': calculate_q1,
        'q3': calculate_q3,
        'ninety_fifth_percentile': calculate_ninety_fifth_percentile,
        #'kurtosis': kurtosis,
        'minimum': calculate_min,
        'maximum': calculate_max,
        'histogram': calculate_histogram,
        'kolmogorov_smirnov': calculate_kolmogorov_smirnov,
        'hellinger_distance': calculate_hellinger_distance,
        'frequency_plot': calculate_frequencies_plot,
        'observation_length_distribution': calculate_observation_length_distribution,
        'missing_values_count': missing_values_count, 
        'mode': calculate_mode,
    },
    'utility': {}
}
