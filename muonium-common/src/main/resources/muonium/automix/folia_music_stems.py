"""Persistent, local CPU inference for the portable four-track player. No file or network outputs."""
import sys
import numpy as np
import onnxruntime as ort

size = 172032
opt = ort.SessionOptions()
opt.intra_op_num_threads = int(sys.argv[2])
opt.inter_op_num_threads = 1
opt.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
opt.enable_cpu_mem_arena = False
opt.enable_mem_pattern = False
opt.add_session_config_entry("session.intra_op.allow_spinning", "0")
opt.add_session_config_entry("session.inter_op.allow_spinning", "0")
session = ort.InferenceSession(sys.argv[1], sess_options=opt, providers=["CPUExecutionProvider"])
source = session.get_inputs()[0]
if source.shape != [1, 2, size]:
    raise ValueError("Unexpected HTDemucs input")
while True:
    data = sys.stdin.buffer.read(2 * size * 4)
    if not data:
        break
    batch = np.frombuffer(data, dtype="<f4").reshape(1, 2, size)
    prediction = session.run(None, {source.name: batch})[0]
    if prediction.shape != (1, 4, 2, size):
        raise ValueError("Unexpected HTDemucs output")
    # Keep actual stereo evidence during separation. Each output becomes a single point emitter.
    mono = (prediction[0, :, 0] + prediction[0, :, 1]) * .5
    sys.stdout.buffer.write(mono.astype("<f4", copy=False).tobytes())
    sys.stdout.buffer.flush()
