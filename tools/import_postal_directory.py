"""Build the bundled lookup files from the Department of Posts CSV."""

import csv
import gzip
from pathlib import Path
import re
import sys


STATES = {
    "AN": "Andaman and Nicobar Islands", "AP": "Andhra Pradesh",
    "AR": "Arunachal Pradesh", "AS": "Assam", "BR": "Bihar",
    "CH": "Chandigarh", "CG": "Chhattisgarh",
    "DH": "Dadra and Nagar Haveli and Daman and Diu",
    "DL": "Delhi", "GA": "Goa", "GJ": "Gujarat", "HR": "Haryana",
    "HP": "Himachal Pradesh", "JK": "Jammu and Kashmir", "JH": "Jharkhand",
    "KA": "Karnataka", "KL": "Kerala", "LA": "Ladakh", "LD": "Lakshadweep",
    "MP": "Madhya Pradesh", "MH": "Maharashtra", "MN": "Manipur",
    "ML": "Meghalaya", "MZ": "Mizoram", "NL": "Nagaland", "OD": "Odisha",
    "PY": "Puducherry", "PB": "Punjab", "RJ": "Rajasthan", "SK": "Sikkim",
    "TN": "Tamil Nadu", "TS": "Telangana", "TR": "Tripura",
    "UP": "Uttar Pradesh", "UK": "Uttarakhand", "WB": "West Bengal",
}


def build(source, destination):
    state_codes = {name.upper(): code for code, name in STATES.items()}
    state_codes["THE DADRA AND NAGAR HAVELI AND DAMAN AND DIU"] = "DH"
    with source.open(encoding="utf-8-sig", newline="") as file:
        records = {
            (row["Pincode"], state_codes[row["StateName"]], row["OfficeName"].strip())
            for row in csv.DictReader(file)
        }
    if {code for _, code, _ in records} != STATES.keys():
        raise ValueError("The directory must cover every state and union territory.")
    for pin, _, office in records:
        if not re.fullmatch(r"[1-9][0-9]{5}", pin) or not 0 < len(office) <= 150:
            raise ValueError("Invalid PIN or office name in source.")
        if any(character in office for character in "\t\r\n"):
            raise ValueError("Invalid separator in office name.")

    destination.mkdir(parents=True, exist_ok=True)
    states = "".join(f"{code}\t{name}\n" for code, name in STATES.items())
    (destination / "states.tsv").write_bytes(states.encode("utf-8"))
    offices = "".join(f"{pin}\t{code}\t{office}\n" for pin, code, office in sorted(records))
    (destination / "offices.tsv.gz").write_bytes(gzip.compress(offices.encode("utf-8"), mtime=0))
    print(f"{len(records)} unique postal records, {len({pin for pin, _, _ in records})} PINs.")


if __name__ == "__main__":
    root = Path(__file__).resolve().parents[1]
    build(Path(sys.argv[1]), root / "src/main/resources/postal")
