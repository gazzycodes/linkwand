#!/usr/bin/env python3
"""Packs a person-finding network from MediaPipe (Apache 2.0) into the small format that src/net.rs reads.

usage: python3 pack.py selfie_segmentation_landscape.tflite wide.net
The networks come from Google's npm package @mediapipe/selfie_segmentation 0.1.1675465747. Needs: pip install tflite numpy

Format, little endian: "SKN1", then the number of steps, then the steps. Tensors are numbered; 0 is the picture.
A step is: kind, output, input a, input b, then for each kind its numbers. Weights follow as half floats.
"""
import struct
import sys

import numpy as np
import tflite

KINDS = dict(conv=1, depthwise=2, relu=3, hard_swish=4, logistic=5, add=6, mul=7, mean=8, grow=9, upconv=10)
OPS = {v: k for k, v in vars(tflite.BuiltinOperator).items() if isinstance(v, int)}


def main(source, target):
    model = tflite.Model.GetRootAsModel(open(source, "rb").read(), 0)
    graph = model.Subgraphs(0)
    weights = {}
    names = {int(graph.Inputs(0)): 0}
    steps = []

    def constant(index):
        tensor = graph.Tensors(index)
        data = model.Buffers(tensor.Buffer()).DataAsNumpy()
        return np.frombuffer(data.tobytes(), np.float16).reshape(tensor.ShapeAsNumpy())

    def number(index):
        return names.setdefault(int(index), len(names))

    def step(kind, out, a, b=0, extra=(), arrays=()):
        body = struct.pack("<4H", KINDS[kind], number(out), number(a), b)
        body += struct.pack(f"<{len(extra)}H", *extra)
        steps.append(body + b"".join(x.astype("<f2").tobytes() for x in arrays))

    def options(op, kind):
        table = op.BuiltinOptions()
        found = kind()
        found.Init(table.Bytes, table.Pos)
        return found

    for i in range(graph.OperatorsLength()):
        op = graph.Operators(i)
        code = model.OperatorCodes(op.OpcodeIndex())
        name = OPS[max(code.BuiltinCode(), code.DeprecatedBuiltinCode())]
        ins, out = [int(x) for x in op.InputsAsNumpy()], int(op.Outputs(0))
        if name == "DEQUANTIZE":
            weights[out] = constant(ins[0])
        elif name == "CONV_2D":
            o = options(op, tflite.Conv2DOptions)
            w = weights[ins[1]]
            assert o.Padding() == tflite.Padding.SAME or w.shape[1:3] == (1, 1)
            assert o.FusedActivationFunction() == 0
            step("conv", out, ins[0], 0, (w.shape[0], w.shape[3], w.shape[1], w.shape[2], o.StrideH()), (w, weights[ins[2]]))
        elif name == "DEPTHWISE_CONV_2D":
            o = options(op, tflite.DepthwiseConv2DOptions)
            assert o.Padding() == tflite.Padding.SAME and o.FusedActivationFunction() == 0 and o.DepthMultiplier() == 1
            w = weights[ins[1]]
            step("depthwise", out, ins[0], 0, (w.shape[3], w.shape[1], w.shape[2], o.StrideH()), (w, weights[ins[2]]))
        elif name in ("RELU", "HARD_SWISH", "LOGISTIC"):
            step(name.lower(), out, ins[0])
        elif name in ("ADD", "MUL"):
            step(name.lower(), out, ins[0], number(ins[1]))
        elif name == "MEAN":
            step("mean", out, ins[0])
        elif name == "AVERAGE_POOL_2D":
            o = options(op, tflite.Pool2DOptions)
            shape = graph.Tensors(ins[0]).ShapeAsNumpy()
            assert (o.FilterHeight(), o.FilterWidth()) == (shape[1], shape[2])
            step("mean", out, ins[0])
        elif name == "RESIZE_BILINEAR":
            o = options(op, tflite.ResizeBilinearOptions)
            shape = graph.Tensors(out).ShapeAsNumpy()
            step("grow", out, ins[0], 0, (int(shape[1]), int(shape[2]), int(o.AlignCorners()), int(o.HalfPixelCenters())))
        elif name == "CUSTOM":
            assert code.CustomCode() == b"Convolution2DTransposeBias"
            padding, down, right = struct.unpack("<3i", op.CustomOptionsAsNumpy().tobytes())
            w = weights[ins[1]]
            assert w.shape[1:3] == (2, 2) and (down, right) == (2, 2)
            step("upconv", out, ins[0], 0, (w.shape[0], w.shape[3]), (w, weights[ins[2]]))
        else:
            raise SystemExit(f"unknown step {name}")
    _, height, width, _ = graph.Tensors(graph.Inputs(0)).ShapeAsNumpy()
    head = b"SKN1" + struct.pack("<4H", height, width, len(steps), len(names))
    open(target, "wb").write(head + b"".join(steps))
    print(target, len(steps), "steps,", sum(map(len, steps)), "bytes")


main(*sys.argv[1:])
