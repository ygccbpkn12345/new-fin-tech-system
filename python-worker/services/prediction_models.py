"""Optional neural networks used only by get_predication."""

from torch import nn


class GRUModel(nn.Module):
    def __init__(self, input_size, hidden_size=64, num_layers=2, dropout=0.1):
        super().__init__()
        self.gru = nn.GRU(
            input_size=input_size,
            hidden_size=hidden_size,
            num_layers=num_layers,
            batch_first=True,
            dropout=dropout,
        )
        self.out = nn.Sequential(
            nn.Linear(hidden_size, hidden_size // 2), nn.ReLU(), nn.Linear(hidden_size // 2, 1)
        )

    def forward(self, x):
        # x: (B, seq_len, F)
        out, h = self.gru(x)  # out: (B, seq_len, hidden)
        last = out[:, -1, :]  # (B, hidden)
        return self.out(last)  # (B, 1)


class TransformerModel(nn.Module):
    def __init__(
        self, input_size, d_model=64, nhead=4, num_layers=3, dim_feedforward=128, dropout=0.1
    ):
        super().__init__()
        self.input_proj = nn.Linear(input_size, d_model)
        encoder_layer = nn.TransformerEncoderLayer(
            d_model=d_model,
            nhead=nhead,
            dim_feedforward=dim_feedforward,
            dropout=dropout,
            activation="relu",
            batch_first=True,
        )
        self.transformer = nn.TransformerEncoder(encoder_layer, num_layers=num_layers)
        self.pool = nn.AdaptiveAvgPool1d(1)  # we'll transpose to (B, d_model, seq_len) then pool
        self.head = nn.Sequential(
            nn.Linear(d_model, d_model // 2), nn.ReLU(), nn.Linear(d_model // 2, 1)
        )

    def forward(self, x):
        # x: (B, seq_len, F)
        x = self.input_proj(x)  # (B, seq_len, d_model)
        x = self.transformer(x)  # (B, seq_len, d_model)
        # pool over seq_len
        x_t = x.permute(0, 2, 1)  # (B, d_model, seq_len)
        pooled = self.pool(x_t).squeeze(-1)  # (B, d_model)
        return self.head(pooled)  # (B,1)
