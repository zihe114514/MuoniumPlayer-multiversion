"""One local CPU session shared by sequential requests. No file or network outputs."""
import sys
if sys.platform != "win32":
    raise SystemExit("Portable tracks require Windows")

import numpy as np
import onnxruntime as ort

tracks = int(sys.argv[3])
size = {4: 172032, 6: 343980}[tracks]
opt = ort.SessionOptions()
opt.intra_op_num_threads = int(sys.argv[2])
opt.inter_op_num_threads = 1
opt.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
# In these fixed attention graphs, reserving the whole reuse plan pins hundreds
# of MiB. Allow transient tensors to return to the arena between layers.
opt.enable_mem_reuse = False
opt.enable_cpu_mem_arena = True
opt.enable_mem_pattern = False
if tracks == 6:
    # Constant folding expands this export's fixed inverse-STFT normalization
    # into a large sequence of intermediate tensors during session creation.
    opt.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
opt.add_session_config_entry("session.intra_op.allow_spinning", "0")
opt.add_session_config_entry("session.inter_op.allow_spinning", "0")
# Importing the runtime overlaps Java's model digest. Wait for validation before opening weights.
if sys.stdin.buffer.read(1) != b"L":
    raise SystemExit()
trim = ort.RunOptions()
trim.add_run_config_entry("memory.enable_memory_arena_shrinkage", "cpu:0")
session = ort.InferenceSession(sys.argv[1], sess_options=opt, providers=["CPUExecutionProvider"])
source = session.get_inputs()[0]
if source.shape != [1, 2, size] or source.type != "tensor(float)":
    raise ValueError("Unexpected HTDemucs input")
batch = np.empty((1, 2, size), dtype="<f4")
mono = np.empty((tracks, size), dtype="<f4")
# The player picks the current playback window only after session startup.
sys.stdout.buffer.write(b"R")
sys.stdout.buffer.flush()
while True:
    command = sys.stdin.buffer.read(1)
    if not command:
        break
    if command == b"P":
        sys.stdout.buffer.write(b"R")
        sys.stdout.buffer.flush()
        continue
    if command not in (b"B", b"T"):
        raise ValueError("Invalid window command")
    length = sys.stdin.buffer.readinto(batch)
    if length != batch.nbytes:
        raise EOFError("Truncated stereo block")
    prediction = session.run(None, {source.name: batch}, trim if command == b"T" else None)[0]
    if prediction.shape != (1, tracks, 2, size):
        raise ValueError("Unexpected HTDemucs output")
    # Keep actual stereo evidence during separation. Each output becomes a single point emitter.
    np.add(prediction[0, :, 0], prediction[0, :, 1], out=mono)
    del prediction
    mono *= .5
    sys.stdout.buffer.write(mono)
    sys.stdout.buffer.flush()
