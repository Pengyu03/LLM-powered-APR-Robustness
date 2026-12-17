import json
import subprocess
from itertools import combinations
import random
import os
import argparse
from pathlib import Path
import shutil

input_file = 'single_function_repair.json'
java_class_path = os.pathsep.join(("bin", "javaparser-core-3.25.8.jar"))
output_directory = "disturbed"
filenames = []  # Selected Defects4J bug IDs, or supply --bugs on the command line


def clean_parse_d4j():
    global input_file
    with open(input_file, "r", encoding="utf-8") as f:
        result = json.load(f)
    cleaned_result = {}
    for k, v in result.items():
        lines = v['buggy'].splitlines()
        leading_white_space = len(lines[0]) - len(lines[0].lstrip())
        cleaned_result[k + ".java"] = {"buggy": "\n".join([line[leading_white_space:] for line in lines])}
        lines = v['fix'].splitlines()
        leading_white_space = len(lines[0]) - len(lines[0].lstrip())
        cleaned_result[k + ".java"]["fix"] = "\n".join([line[leading_white_space:] for line in lines])
    return cleaned_result


def run_java_program(java_code, perturbation_sequence, probe=False):
    global java_class_path
    perturbation_string = ",".join(map(str, perturbation_sequence))
    command = ['java', '-cp', java_class_path, 'Main', java_code, perturbation_string]
    if probe:
        command.append('--probe')

    try:
        result = subprocess.run(command, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        if result.stdout:
            return extract_code(result.stdout)
        if result.stderr:
            print("Errors:", result.stderr)
    except subprocess.CalledProcessError as e:
        print("Failed to run Java program:", e)


def extract_code(output):
    start_marker = "---START OF CODE---"
    end_marker = "---END OF CODE---"
    start_idx = output.find(start_marker)
    end_idx = output.find(end_marker)
    if start_idx != -1 and end_idx > start_idx:
        return output[start_idx + len(start_marker):end_idx].strip()
    return None


def is_valid_transformation(original_code, transformed_code):
    return original_code.replace(" ", "").replace("\n", "") != transformed_code.replace(" ", "").replace("\n", "")


def generate_valid_perturbations(java_code):
    possible_perturbations = [1,2,3,4,5,6,7,8,9]  # 1 to 9
    valid_perturbations = []

    for perturbation in possible_perturbations:
        transformed_code = run_java_program(java_code, [perturbation], probe=True)
        if transformed_code and is_valid_transformation(java_code, transformed_code):
            valid_perturbations.append(perturbation)

    return valid_perturbations


def generate_all_combinations(valid_perturbations):
    all_combinations = []
    n = len(valid_perturbations)
    for r in range(1, n + 1):
        comb = list(combinations(valid_perturbations, r))
        all_combinations.append(comb)
    return all_combinations


def filter_combinations(all_combinations):
    filtered_combinations = []
    for comb in all_combinations:
        if len(comb) > 20:
            filtered_combinations.append(random.sample(comb, 20))
        else:
            filtered_combinations.append(comb)
    return filtered_combinations


def save_code_to_file(base_name, perturbation_sequence, code):
    global output_directory
    directory = output_directory + '/' + base_name
    if not os.path.exists(directory):
        os.makedirs(directory)  # 如果目录不存在则创建

    sequence_str = ''.join(map(str, perturbation_sequence))  # 将序列转换为字符串
    file_name = f"{base_name}-{sequence_str}.java"  # 生成文件名
    file_path = os.path.join(directory, file_name)  # 完整的文件路径

    # 移除代码开头的 "public class MyClass {" 和结尾的 "}"
    if code.startswith("public class MyClass {"):
        code = code[len("public class MyClass {"):-1].strip()  # 去除最后的 "}" 和开头的 "public class MyClass {"

    try:
        with open(file_path, 'w', encoding='utf-8') as file:
            file.write(code)  # 写入处理后的代码
        print(f"Code saved to {file_path}")
    except OSError as e:
        print(f"Failed to save file due to an OS error: {e}")


def screen_archive(original_code, directory, destination, class_path):
    """Reuse the recorded draws. Decide eligibility before reading any variant."""
    result = subprocess.run(
        ['java', '-cp', class_path, 'Main', original_code, '--screen'],
        check=True, stdout=subprocess.PIPE, text=True, encoding='utf-8')
    if not result.stdout.startswith('Blocked:'):
        raise ValueError(f'Cannot screen {directory.name}: {result.stdout[:160]}')
    blocked = set(result.stdout.partition(':')[2].strip().replace(',', ''))
    for variant in sorted(directory.glob('*.java')):
        base, sep, ids = variant.stem.rpartition('-')
        if not sep or base != directory.name or not ids or set(ids) - set('123456789'):
            raise ValueError(f'Unexpected archived filename: {variant.name}')
        if blocked.isdisjoint(ids):
            destination.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(variant, destination / variant.name)


def filter_archive(archive, output, inputs, class_path):
    archive = Path(archive).resolve(strict=True)
    output = Path(output).resolve()
    if not archive.is_dir() or archive == output or archive in output.parents:
        raise ValueError('Specify an archive directory and a separate output directory')
    if output.exists() and any(output.iterdir()):
        raise ValueError('Use an empty output directory to avoid mixing old and new results')
    for folder in sorted(archive.iterdir()):
        if folder.is_dir() and any(folder.glob('*.java')):
            screen_archive(inputs(folder.name), folder, output / folder.name, class_path)

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--archive", help="Filter a previously generated directory of cases")
    parser.add_argument("--output", default=output_directory)
    parser.add_argument("--input", default=input_file)
    parser.add_argument("--bugs", nargs="+", default=filenames)
    args = parser.parse_args()
    output_directory = args.output
    input_file = args.input
    cleaned_data = clean_parse_d4j()  # 解析和清理数据
    if args.archive:
        def read_original(name):
            return "public class MyClass {" + cleaned_data[name + ".java"]["buggy"] + "}"
        filter_archive(args.archive, output_directory, read_original, java_class_path)
        raise SystemExit(0)

    if not args.bugs:
        parser.error('Supply --bugs with the selected Defects4J IDs or set filenames')
    for base_name in args.bugs:
        original_code = f"public class MyClass {{{cleaned_data[f'{base_name}.java']['buggy']}}}"  # 构建原始代码字符串
        valid_perturbations = generate_valid_perturbations(original_code)  # 生成有效的变换序列
        all_combinations = generate_all_combinations(valid_perturbations)  # 生成所有变换组合
        filtered_combinations = filter_combinations(all_combinations)  # 过滤变换组合

        # 处理每个变换组合
        for perturbation_sequence in filtered_combinations:
            for combination in perturbation_sequence:
                transformed_code = run_java_program(original_code, combination)  # 运行Java程序进行代码变换
                if transformed_code and is_valid_transformation(original_code, transformed_code):
                    save_code_to_file(base_name, combination, transformed_code)  # 保存变换后的代码
