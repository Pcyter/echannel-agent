"""日志脱敏器（与出网脱敏为两套规则；实现见 logging_setup）。"""

from pyagent.logging_setup import mask_log_text, mask_pii, mask_secrets

__all__ = ["mask_log_text", "mask_pii", "mask_secrets"]
