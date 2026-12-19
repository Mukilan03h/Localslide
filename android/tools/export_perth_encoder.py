# Exports the PerTh watermark encoder (pip install resemble-perth==1.0.1 onnx onnxruntime) to app/src/main/assets:
#   python tools/export_perth_encoder.py app/src/main/assets/perth_encoder.onnx
import sys, torch, numpy as np, onnxruntime as ort
from perth.perth_net.perth_net_implicit.perth_watermarker import PerthImplicitWatermarker
w = PerthImplicitWatermarker(); enc = w.perth_net.encoder.eval()
class E(torch.nn.Module):
    def __init__(s, e): super().__init__(); s.e = e
    def forward(s, mag): return s.e(mag)[0]           # (1, 1025, T) normalised dB magnitude -> watermarked
m = E(enc); x = torch.rand(1, 1025, 200)
out = sys.argv[1]
torch.onnx.export(m, (x,), out, input_names=["magspec"], output_names=["watermarked"],
                  dynamic_axes={"magspec": {2: "frames"}, "watermarked": {2: "frames"}}, opset_version=17, dynamo=False)
s = ort.InferenceSession(out)
for T in (37, 400):
    x = torch.rand(1, 1025, T)
    d = np.abs(s.run(None, {"magspec": x.numpy()})[0] - m(x).detach().numpy()).max(); print(T, "max diff", d)
print("subband", enc.subband)
