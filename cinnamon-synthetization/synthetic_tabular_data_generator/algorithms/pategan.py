from pathlib import Path
from typing import Any, Dict, Optional

import cloudpickle
import pandas as pd

from synthcity.plugins import Plugins
from synthetic_tabular_data_generator.algorithms.ctgan import fit_capturing_generator_loss
from synthetic_tabular_data_generator.tabular_data_synthesizer import TabularDataSynthesizer



class PateganSynthesizer(TabularDataSynthesizer):
    """Wrapper for SynthCity's PATE-GAN plugin. Structure similar to CtganSynthesizer"""


    def __init__(
        self,
        attribute_configuration: Optional[Dict[str, Any]] = None,
        anonymization_configuration: Optional[Dict[str, Any]] = None,
    ) -> None:
        super().__init__(attribute_configuration, anonymization_configuration)
        self.attribute_config: Optional[Dict[str, Any]] = None
        self.dataset: Optional[pd.DataFrame] = None
        self._model_kwargs: Optional[Dict[str, Any]] = None
        self.synthesizer = None
        self._sampling: Optional[Dict[str, Any]] = None


    def _initialize_anonymization_configuration(self, config: Dict[str, Any]) -> None:
        """Initialize synthesizer and sampling parameters."""
        synth_params = config["synthetization_configuration"]["algorithm"]["model_parameter"]
        training_params = config["synthetization_configuration"]["algorithm"]["model_fitting"]
        hidden_layers = int(synth_params["number_of_layers"])
        hidden_units = int(synth_params["number_of_units_in_layers"])
        batch_size = int(training_params["batch_size"])
        epsilon = float(training_params["epsilon"])   # privacy budget

        self._model_kwargs = {
            # GAN
            "n_iter": int(training_params["epochs"]),
            "generator_n_layers_hidden": hidden_layers,
            "generator_n_units_hidden": hidden_units,
            "discriminator_n_layers_hidden": hidden_layers,
            "discriminator_n_units_hidden": hidden_units,
            "generator_n_iter": 10,
            "lr": float(2e-4),
            "weight_decay": float(1e-6),
            "batch_size": batch_size,
            "discriminator_n_iter": 1,
            "workspace": Path("workspace"),
            "compress_dataset": False,
            "sampling_patience": 500,
            # Privacy
            "epsilon": epsilon,
            # PATE-specific
            "n_teachers": int(training_params["n_teachers"]),
            "teacher_template": "xgboost",
            "lamda": float(training_params["lamda"]),
            "alpha": int(training_params["alpha"]),


        }
        self._sampling = config["synthetization_configuration"]["algorithm"]["sampling"]

    def _initialize_attribute_configuration(self, attribute_config: Dict[str, Any]) -> None:
        """Store the attribute configuration."""
        self.attribute_config = attribute_config

    def _initialize_dataset(self, df: pd.DataFrame) -> None:
        """Store the dataset."""
        self.dataset = df

    def _initialize_synthesizer(self) -> None:
        """Create the synthcity plugin instance."""
        self.synthesizer = Plugins().get("pategan", **self._model_kwargs)

    def _fit(self) -> Optional[float]:
        """Fit the synthesizer and return the final-epoch generator loss.

        PATE-GAN refits its GAN once per teacher round, so the value is the
        generator loss of the last epoch of the last round.
        """
        return fit_capturing_generator_loss(self.synthesizer, self.dataset, "pategan")

    def _sample(self) -> pd.DataFrame:
        """Generate synthetic samples."""
        num_samples: int = self._sampling["num_samples"]
        return self.synthesizer.generate(num_samples).dataframe()

    def _get_model(self) -> bytes:
        """Serialize the synthesizer instance."""
        return cloudpickle.dumps(self)

    def _load_model(self, filepath: str) -> "PateganSynthesizer":
        """Load a serialized synthesizer instance from disk."""
        with open(filepath, "rb") as f:
            model: "PateganSynthesizer" = cloudpickle.load(f)
        return model

    def _save_data(self, sample: pd.DataFrame, filename: str) -> None:
        """Write sampled data to CSV."""
        sample.to_csv(filename, index=False)