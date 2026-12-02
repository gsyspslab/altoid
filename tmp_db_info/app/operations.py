OPERATION_LABELS = {
    3: "CREATE",
    4: "UPDATE",
    5: "DELETE",
    6: "UPDATE",
    8: "OTHER",
}


def operation_label(oper_type: int | None) -> str:
    if oper_type is None:
        return "OTHER"
    return OPERATION_LABELS.get(oper_type, f"TYPE_{oper_type}")